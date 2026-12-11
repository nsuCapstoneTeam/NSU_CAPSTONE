import contextlib
import importlib.util
import io
import os
from pathlib import Path
import shutil
import struct
import subprocess
import sys
import tempfile
import unittest
from unittest import mock
from xml.sax.saxutils import quoteattr
import zipfile

spec = importlib.util.spec_from_file_location("ci_test_shards", Path(__file__).resolve().parents[1] / "ci_test_shards.py")
shards = importlib.util.module_from_spec(spec)
spec.loader.exec_module(shards)


def setUpModule():
    """CLI 시험이 호출자(CI backend-lint 등)의 GITHUB_STEP_SUMMARY·GITHUB_OUTPUT 대신 임시 파일에 쓰게 한다."""
    folder = tempfile.TemporaryDirectory()
    unittest.addModuleCleanup(folder.cleanup)
    patcher = mock.patch.dict(os.environ, {"GITHUB_STEP_SUMMARY": str(Path(folder.name) / "summary.md"),
                                           "GITHUB_OUTPUT": str(Path(folder.name) / "output")})
    patcher.start()
    unittest.addModuleCleanup(patcher.stop)


class GateTest(unittest.TestCase):
    def test_gate_succeeds_when_all_shards_passed_or_were_skipped_for_frontend_only_change(self):
        self.assertTrue(shards.judge_gate("success", "true", "success")[0])
        self.assertTrue(shards.judge_gate("success", "false", "skipped")[0])

    def test_gate_fails_for_every_other_combination_and_names_the_inputs_in_the_reason(self):
        cases = [
            ("success", "true", "failure"),
            ("success", "true", "cancelled"),
            ("success", "true", "skipped"),
            ("success", "false", "success"),
            ("success", "false", "failure"),
            ("success", "false", "cancelled"),
            ("failure", "true", "success"),
            ("failure", "false", "skipped"),
            ("cancelled", "true", "success"),
            ("cancelled", "false", "skipped"),
            ("skipped", "false", "skipped"),
            ("skipped", "true", "success"),
            ("success", "", "success"),
            ("success", "", "skipped"),
            ("success", "TRUE", "success"),
            ("success", "maybe", "skipped"),
        ]
        for changes, backend, result in cases:
            with self.subTest(changes=changes, backend=backend, shards=result):
                ok, reason = shards.judge_gate(changes, backend, result)
                self.assertFalse(ok)
                self.assertIn(changes, reason)
                self.assertIn(backend, reason)
                self.assertIn(result, reason)


HEAD_SHA = "b" * 40
BASE_SHA = "a" * 40


class JudgeChangesTest(unittest.TestCase):
    def judge(self, paths, event="pull_request", parents=(BASE_SHA, HEAD_SHA), head_sha=HEAD_SHA):
        return shards.judge_changes(event, list(parents), head_sha, list(paths))

    def test_backend_is_false_when_every_changed_path_is_under_frontend(self):
        backend, reason = self.judge(["frontend/src/App.jsx", "frontend/package.json"])
        self.assertFalse(backend)
        self.assertIn("2", reason)
        self.assertIn("frontend/", reason)

    def test_backend_is_true_and_reason_names_the_first_path_outside_frontend(self):
        backend, reason = self.judge(["frontend/a.js", "backend/build.gradle", "README.md"])
        self.assertTrue(backend)
        self.assertIn("backend/build.gradle", reason)
        self.assertNotIn("README.md", reason)

    def test_lookalike_paths_and_root_files_are_not_treated_as_frontend(self):
        for path in ("frontend-old/a.js", "frontend", "frontendx/a.js", "README.md", "Frontend/a.js"):
            with self.subTest(path=path):
                backend, reason = self.judge(["frontend/a.js", path])
                self.assertTrue(backend)
                self.assertIn(path, reason)

    def test_backend_is_true_when_no_file_changed(self):
        backend, reason = self.judge([])
        self.assertTrue(backend)
        self.assertIn("바뀐 파일이 없", reason)

    def test_backend_is_true_for_events_other_than_pull_request(self):
        for event in ("push", "merge_group", "workflow_dispatch", ""):
            with self.subTest(event=event):
                backend, reason = self.judge(["frontend/a.js"], event=event)
                self.assertTrue(backend)
                self.assertIn("pull_request", reason)

    def test_backend_is_true_when_head_is_not_a_two_parent_merge_commit(self):
        for parents in ((), (BASE_SHA,), (BASE_SHA, HEAD_SHA, "c" * 40)):
            with self.subTest(parents=len(parents)):
                backend, reason = self.judge(["frontend/a.js"], parents=parents)
                self.assertTrue(backend)
                self.assertIn("부모", reason)

    def test_backend_is_true_when_second_parent_is_not_the_pull_request_head(self):
        backend, reason = self.judge(["frontend/a.js"], head_sha="d" * 40)
        self.assertTrue(backend)
        self.assertIn("head", reason)


class WeightsTest(unittest.TestCase):
    def weights_file(self, text):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        path = Path(temp.name) / "ci_test_weights.txt"
        path.write_text(text, encoding="utf-8")
        return path

    def test_read_weights_skips_comments_and_blank_lines_and_converts_seconds_to_tenths(self):
        path = self.weights_file("# 주석\n\ncom.a.SlowIntegrationTest 339\n  \ncom.b.LogTest 45\n")

        self.assertEqual({"com.a.SlowIntegrationTest": 3390, "com.b.LogTest": 450}, shards.read_weights(path))

    def test_read_weights_rejects_malformed_lines_and_names_the_line_number(self):
        for bad in ("com.a.Foo", "com.a.Foo abc", "com.a.Foo 1 2", "com.a.Foo -3", "com.a.Foo 2.5"):
            with self.subTest(line=bad):
                path = self.weights_file("# 주석\ncom.a.Ok 10\n" + bad + "\n")
                with self.assertRaises(ValueError) as caught:
                    shards.read_weights(path)
                self.assertIn("3", str(caught.exception))
                self.assertIn(bad, str(caught.exception))

    def test_read_weights_rejects_a_class_listed_twice(self):
        path = self.weights_file("com.a.Foo 10\ncom.a.Foo 20\n")
        with self.assertRaises(ValueError) as caught:
            shards.read_weights(path)
        self.assertIn("com.a.Foo", str(caught.exception))

    def test_unlisted_classes_get_the_name_based_default_and_the_table_wins(self):
        weights = {"com.a.FastIntegrationTest": 3000}

        self.assertEqual(22, shards.class_weight("com.a.UserApiIntegrationTest", weights))
        self.assertEqual(5, shards.class_weight("com.a.UserServiceTest", weights))
        self.assertEqual(3000, shards.class_weight("com.a.FastIntegrationTest", weights))
        self.assertEqual(5, shards.class_weight("com.a.IntegrationTestSupport", weights))


class AssignShardsTest(unittest.TestCase):
    CLASSES = ["com.x.Big", "com.x.MidA", "com.x.MidB", "com.x.LateIntegrationTest", "com.x.Tiny"]
    WEIGHTS = {"com.x.Big": 3000, "com.x.MidA": 500, "com.x.MidB": 500}

    def test_every_class_lands_in_exactly_one_shard(self):
        result = shards.assign_shards(self.CLASSES, self.WEIGHTS, 3)

        self.assertEqual(3, len(result))
        flat = [name for shard in result for name in shard]
        self.assertEqual(sorted(self.CLASSES), sorted(flat))

    def test_heaviest_classes_go_first_to_the_lightest_shard_and_lowest_number_wins_a_tie(self):
        result = shards.assign_shards(self.CLASSES, {"com.x.Big": 1000, "com.x.MidA": 500, "com.x.MidB": 500}, 2)

        self.assertEqual([["com.x.Big", "com.x.LateIntegrationTest"], ["com.x.MidA", "com.x.MidB", "com.x.Tiny"]], result)

    def test_equal_weights_are_ordered_by_full_class_name_not_simple_name(self):
        result = shards.assign_shards(["com.b.ATest", "com.a.ZTest"], {}, 2)

        self.assertEqual([["com.a.ZTest"], ["com.b.ATest"]], result)

    def test_equal_weights_are_ordered_by_character_code_so_uppercase_comes_first(self):
        result = shards.assign_shards(["com.q.alpha", "com.q.Beta"], {}, 2)

        self.assertEqual([["com.q.Beta"], ["com.q.alpha"]], result)

    def test_input_order_does_not_change_the_result(self):
        expected = shards.assign_shards(self.CLASSES, self.WEIGHTS, 4)

        self.assertEqual(expected, shards.assign_shards(list(reversed(self.CLASSES)), self.WEIGHTS, 4))
        self.assertEqual(expected, shards.assign_shards(self.CLASSES[2:] + self.CLASSES[:2], self.WEIGHTS, 4))

    def test_nested_classes_follow_their_outer_class(self):
        result = shards.assign_shards(["com.x.Outer", "com.x.Outer$Inner", "com.x.Outer$Inner$Deep", "com.x.Other"], {}, 2)

        self.assertEqual(sorted(["com.x.Outer", "com.x.Other"]), sorted(name for shard in result for name in shard))
        self.assertEqual(1, sum("com.x.Outer" in shard for shard in result))

    def test_a_new_class_without_a_table_entry_is_assigned_with_its_name_default(self):
        result = shards.assign_shards(["com.x.Heavy", "com.x.NewApiIntegrationTest", "com.x.NewHelper"], {"com.x.Heavy": 1000}, 2)

        self.assertEqual([["com.x.Heavy"], ["com.x.NewApiIntegrationTest", "com.x.NewHelper"]], result)


def touch_classes(root, *names):
    for name in names:
        target = Path(root) / (name + ".class")
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_bytes(b"")


class ClassFolderTest(unittest.TestCase):
    def test_list_classes_finds_outer_classes_and_every_class_file_but_ignores_module_and_package_info(self):
        with tempfile.TemporaryDirectory() as root:
            touch_classes(root, "a/Foo", "a/Foo$Inner", "a/Foo$1", "a/Bar", "module-info", "a/package-info")
            (Path(root) / "a" / "notes.txt").write_text("x", encoding="utf-8")

            outer, files = shards.list_classes(root)

        self.assertEqual({"a.Foo", "a.Bar"}, outer)
        self.assertEqual(["a.Bar", "a.Foo", "a.Foo$1", "a.Foo$Inner"], files)

    def test_gradle_patterns_has_the_class_file_and_its_nested_classes_for_each_outer_class(self):
        self.assertEqual(
            ["com/x/Foo.class", "com/x/Foo$*.class", "Top.class", "Top$*.class"],
            shards.gradle_patterns(["com.x.Foo", "Top"]))


class PartitionCheckTest(unittest.TestCase):
    FILES = ["com.x.Foo", "com.x.Foo$Inner", "com.x.Foo$1", "com.x.FooBar", "com.x.FooBar$Inner", "com.x.FooBaz$Inner"]

    def test_similarly_named_classes_are_matched_only_by_their_own_patterns(self):
        split = [shards.gradle_patterns(["com.x.Foo"]), shards.gradle_patterns(["com.x.FooBar", "com.x.FooBaz"])]

        self.assertEqual([], shards.check_partition(self.FILES, split))

    def test_a_class_file_that_no_shard_pattern_matches_is_reported(self):
        split = [shards.gradle_patterns(["com.x.Foo"]), shards.gradle_patterns(["com.x.FooBar"])]

        problems = shards.check_partition(self.FILES, split)

        self.assertEqual(1, len(problems))
        self.assertIn("com.x.FooBaz$Inner", problems[0])

    def test_a_class_file_matched_by_two_shards_is_reported(self):
        split = [shards.gradle_patterns(["com.x.Foo", "com.x.FooBar"]), shards.gradle_patterns(["com.x.FooBar", "com.x.FooBaz"])]

        problems = shards.check_partition(self.FILES, split)

        self.assertEqual(2, len(problems))
        self.assertTrue(all("com.x.FooBar" in problem for problem in problems))

    def test_a_star_does_not_cross_package_separators(self):
        problems = shards.check_partition(["com.x.Foo", "com.x.Foo.Sub$Inner"], [shards.gradle_patterns(["com.x.Foo"])])

        self.assertEqual(1, len(problems))
        self.assertIn("com.x.Foo.Sub$Inner", problems[0])


class SourceScanTest(unittest.TestCase):
    def scan(self, files):
        with tempfile.TemporaryDirectory() as root:
            for relative, text in files.items():
                target = Path(root) / relative
                target.parent.mkdir(parents=True, exist_ok=True)
                target.write_text(text, encoding="utf-8")
            return shards.scan_test_sources(root)

    def test_files_with_a_junit_test_annotation_at_the_start_of_a_line_are_test_classes(self):
        files = {"com/x/FooTest.java": "class FooTest {\n    @Test\n    void a() {}\n}\n"}
        for number, annotation in enumerate(("Test", "ParameterizedTest", "RepeatedTest", "TestFactory", "TestTemplate")):
            files["com/y/Kind%dTest.java" % number] = "class K {\n  @%s(3)\n  void a() {}\n}\n" % annotation

        found = self.scan(files)

        self.assertEqual({"com.x.FooTest", "com.y.Kind0Test", "com.y.Kind1Test", "com.y.Kind2Test",
                          "com.y.Kind3Test", "com.y.Kind4Test"}, found)

    def test_look_alike_annotations_comments_and_no_annotation_are_not_test_classes(self):
        found = self.scan({
            "com/x/Config.java": "@TestConfiguration\nclass Config {}\n",
            "com/x/Instance.java": "@TestInstance(PER_CLASS)\nclass Instance {}\n",
            "com/x/Commented.java": "class Commented {\n    // @Test\n    void a() {}\n}\n",
            "com/x/Inline.java": "class Inline { void a() { call(@Test x); } }\n",
            "com/x/Plain.java": "class Plain {}\n",
            "com/x/Notes.txt": "@Test\n",
        })

        self.assertEqual(set(), found)

    def test_abstract_base_classes_are_not_test_classes_but_nested_only_test_holders_are(self):
        found = self.scan({
            "com/x/BaseTest.java": "abstract class BaseTest {\n    @Test\n    void a() {}\n}\n",
            "com/x/PublicBaseTest.java": "public abstract class PublicBaseTest {\n    @Test\n    void a() {}\n}\n",
            "com/x/HolderTest.java": "class HolderTest {\n    abstract static class Helper {}\n    @Nested\n    class Case {\n        @Test\n        void a() {}\n    }\n}\n",
        })

        self.assertEqual({"com.x.HolderTest"}, found)


class PlanFixture(unittest.TestCase):
    """클래스 폴더, 테스트 소스, 가중치 파일을 임시 폴더에 만드는 공용 준비. 시험 메서드는 두지 않는다."""

    CLASSES = ["com/a/One", "com/a/Two", "com/a/Two$Inner", "com/a/ThreeIntegrationTest", "com/a/Four", "com/a/Helper"]
    TESTS = ["com/a/One", "com/a/Two", "com/a/ThreeIntegrationTest", "com/a/Four"]

    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.classes = self.root / "classes"
        self.sources = self.root / "sources"
        self.weights = self.root / "weights.txt"
        self.weights.write_text("# 표\ncom.a.Two 10\n", encoding="utf-8")
        touch_classes(self.classes, *self.CLASSES)
        for name in self.TESTS:
            target = self.sources / (name + ".java")
            target.parent.mkdir(parents=True, exist_ok=True)
            target.write_text("class X {\n  @Test\n  void a() {}\n}\n", encoding="utf-8")



class PlanIncludesTest(PlanFixture):
    def plan(self, shard, count):
        return shards.plan_includes(self.classes, self.sources, self.weights, shard, count)

    def test_each_shard_gets_its_assigned_classes_and_patterns_and_together_they_cover_every_outer_class(self):
        first, second = self.plan(1, 2), self.plan(2, 2)

        self.assertEqual(["com.a.Two"], first.assigned)
        self.assertEqual(["com.a.Four", "com.a.Helper", "com.a.One", "com.a.ThreeIntegrationTest"], second.assigned)
        self.assertEqual(["com/a/Two.class", "com/a/Two$*.class"], first.patterns)
        self.assertEqual(shards.gradle_patterns(second.assigned), second.patterns)
        self.assertEqual(5, first.total)
        self.assertEqual(5, sum(first.sizes))
        self.assertEqual([len(first.assigned), len(second.assigned)], first.sizes)

    def test_shard_number_outside_the_range_is_rejected(self):
        for shard in (0, 3, -1):
            with self.subTest(shard=shard):
                with self.assertRaises(shards.PlanError) as caught:
                    self.plan(shard, 2)
                self.assertIn("1~2", str(caught.exception))

    def test_missing_or_empty_class_folder_is_rejected(self):
        self.classes = self.root / "nothing"
        with self.assertRaises(shards.PlanError) as caught:
            self.plan(1, 2)
        self.assertIn("클래스 폴더", str(caught.exception))

    def test_a_source_test_class_missing_from_the_class_folder_is_rejected_and_listed(self):
        (self.classes / "com/a/Four.class").unlink()

        with self.assertRaises(shards.PlanError) as caught:
            self.plan(1, 2)

        self.assertIn("com.a.Four", str(caught.exception))

    def test_the_missing_class_failure_points_to_the_known_limits_in_the_adr(self):
        (self.classes / "com/a/Four.class").unlink()

        with self.assertRaises(shards.PlanError) as caught:
            self.plan(1, 2)

        self.assertTrue(str(caught.exception).endswith(
            "판정이 틀릴 수 있는 경우(알려진 한계)는 docs/adr/ci_lint/02_backend_test_shards.md 4절을 본다."), str(caught.exception))

    def test_many_missing_classes_show_the_first_twenty_and_the_total_count(self):
        for number in range(25):
            target = self.sources / ("com/z/Missing%02dTest.java" % number)
            target.parent.mkdir(parents=True, exist_ok=True)
            target.write_text("class X {\n  @Test\n  void a() {}\n}\n", encoding="utf-8")

        with self.assertRaises(shards.PlanError) as caught:
            self.plan(1, 2)

        message = str(caught.exception)
        self.assertIn("25", message)
        self.assertIn("com.z.Missing19Test", message)
        self.assertNotIn("com.z.Missing20Test", message)

    def test_an_empty_shard_is_rejected(self):
        with self.assertRaises(shards.PlanError) as caught:
            self.plan(9, 9)
        self.assertIn("비었", str(caught.exception))

    def test_weight_table_entries_without_a_class_are_returned_as_warnings(self):
        self.weights.write_text("com.a.Two 10\ncom.a.Gone 50\n", encoding="utf-8")

        plan = self.plan(1, 2)

        self.assertEqual(1, len(plan.warnings))
        self.assertIn("com.a.Gone", plan.warnings[0])

    def test_overlapping_or_missing_patterns_are_rejected(self):
        broken = [["com.a.One", "com.a.Two"], ["com.a.Two", "com.a.Four", "com.a.ThreeIntegrationTest"]]
        with mock.patch.object(shards, "assign_shards", return_value=broken):
            with self.assertRaises(shards.PlanError) as caught:
                self.plan(1, 2)

        self.assertIn("com.a.Two", str(caught.exception))
        self.assertIn("com.a.Helper", str(caught.exception))


def write_result(results_dir, class_name, cases=(("a", "pass"),), seconds=1.5, suite_name="표시 이름", classname_in_cases=True):
    """TEST-<클래스>.xml을 쓴다. cases는 (이름, pass|fail|error|skip) 목록이다."""
    counts = {"fail": 0, "error": 0, "skip": 0}
    body = []
    for name, status in cases:
        counts[status] = counts.get(status, 0) + 1
        child = {"fail": "<failure message='x'/>", "error": "<error message='x'/>", "skip": "<skipped/>"}.get(status, "")
        classname = " classname=%s" % quoteattr(class_name) if classname_in_cases else ""
        body.append("<testcase name=%s%s time='0.1'>%s</testcase>" % (quoteattr(name), classname, child))
    xml = ("<?xml version='1.0' encoding='UTF-8'?>\n<testsuite name=%s tests='%d' skipped='%d' failures='%d' errors='%d' time='%s'>\n%s\n</testsuite>\n"
           % (quoteattr(suite_name), len(cases), counts["skip"], counts["fail"], counts["error"], seconds, "\n".join(body)))
    target = Path(results_dir) / ("TEST-%s.xml" % class_name)
    target.parent.mkdir(parents=True, exist_ok=True)
    target.write_text(xml, encoding="utf-8")


class ReadResultsTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.results = Path(temp.name)

    def test_class_names_come_from_testcases_including_nested_classes_and_never_from_the_display_name(self):
        write_result(self.results, "com.a.Foo", suite_name="푸 표시 이름")
        write_result(self.results, "com.a.Foo$Inner", suite_name="안쪽")

        self.assertEqual({"com.a.Foo", "com.a.Foo$Inner"}, shards.read_results(self.results).executed)

    def test_a_suite_without_testcases_is_not_evidence_that_its_class_ran_but_its_time_still_counts(self):
        write_result(self.results, "com.a.Empty", cases=(), seconds=2.0)

        found = shards.read_results(self.results)

        self.assertEqual(set(), found.executed)
        self.assertAlmostEqual(2.0, found.seconds)

    def test_counts_times_and_failed_tests_are_summed_over_all_files(self):
        write_result(self.results, "com.a.Foo", cases=(("ok", "pass"), ("bad", "fail"), ("skip", "skip")), seconds=2.5)
        write_result(self.results, "com.a.Bar", cases=(("boom", "error"), ("fine", "pass")), seconds=1.0)

        found = shards.read_results(self.results)

        self.assertEqual(5, found.tests)
        self.assertEqual(2, found.failures)
        self.assertEqual(1, found.skipped)
        self.assertAlmostEqual(3.5, found.seconds)
        self.assertEqual(["com.a.Bar > boom", "com.a.Foo > bad"], found.failed)

    def test_a_missing_folder_or_a_folder_without_results_has_no_classes(self):
        self.assertEqual(set(), shards.read_results(self.results / "none").executed)
        self.assertEqual(set(), shards.read_results(self.results).executed)


class ReadDiscoveredTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.folder = Path(temp.name) / "discovered"

    def test_names_come_from_testcase_classnames_of_every_file_and_unskipped_names_are_kept_apart(self):
        write_result(self.folder, "com.a.One", cases=(("a()", "skip"),), suite_name="표시 이름")
        write_result(self.folder, "com.a.Two$Inner", cases=(("b()", "skip"), ("c()", "pass")))

        found = shards.read_discovered(self.folder)

        self.assertIsNone(found.problem)
        self.assertEqual({"com.a.One", "com.a.Two$Inner"}, found.names)
        self.assertEqual({"com.a.Two$Inner"}, found.unskipped)

    def test_rows_whose_classname_is_empty_missing_or_has_a_space_are_unnamed_and_left_out_of_the_names(self):
        write_result(self.folder, "com.a.One", cases=(("a()", "skip"),))
        write_result(self.folder, "Gradle Test Run :ciDiscoverTests", cases=(("ParamClass", "pass"),))
        write_result(self.folder, "", cases=(("b()", "skip"),))
        write_result(self.folder, "com.a.NoName", cases=(("c()", "skip"),), classname_in_cases=False)

        found = shards.read_discovered(self.folder)

        self.assertEqual({"com.a.One"}, found.names)
        self.assertEqual(set(), found.unskipped)
        self.assertEqual(["", "", "Gradle Test Run :ciDiscoverTests"], found.unnamed)

    def test_a_missing_folder_a_folder_without_results_or_results_without_testcases_is_a_problem(self):
        self.assertIn("발견 폴더가 없다", shards.read_discovered(self.folder).problem or "")
        self.folder.mkdir()
        self.assertIn("TEST-*.xml이 없다", shards.read_discovered(self.folder).problem or "")
        write_result(self.folder, "com.a.Empty", cases=())
        self.assertIn("testcase가 0개다", shards.read_discovered(self.folder).problem or "")


def write_record(path, *rows):
    """기록 파일을 쓴다. 줄은 공백으로 나눈 칸 문자열이나 칸 목록이다."""
    path = Path(path)
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text("".join("\t".join(row.split() if isinstance(row, str) else row) + "\n" for row in rows),
                    encoding="utf-8")


class ReadRecordTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.path = Path(temp.name) / "record.tsv"

    def test_rows_have_kind_shape_result_name_and_root_and_blank_lines_are_skipped(self):
        self.path.write_text("test\tleaf\tSUCCESS\tp.A$In\tp.A$In\tp.A\n\nsuite\tcomposite\tSUCCESS\tp.A\n",
                             encoding="utf-8")

        rows = shards.read_record(self.path)

        self.assertEqual([("test", "leaf", "SUCCESS", "p.A$In", "p.A"), ("suite", "composite", "SUCCESS", "p.A", "p.A")],
                         [(row.kind, row.shape, row.result, row.name, row.root) for row in rows])

    def test_a_row_with_too_few_fields_or_an_unknown_kind_shape_or_result_is_a_record_error(self):
        for bad in ("suite composite SUCCESS", "test leaf SUCCESS", "event leaf SUCCESS p.A p.A",
                    "test node SUCCESS p.A p.A", "test leaf PASSED p.A p.A"):
            with self.subTest(bad=bad):
                write_record(self.path, "suite composite SUCCESS p.A", bad)

                with self.assertRaises(shards.RecordError) as caught:
                    shards.read_record(self.path)

                self.assertIn(bad.replace(" ", "\t"), str(caught.exception))

    def test_a_missing_record_file_is_a_record_error_naming_the_path(self):
        with self.assertRaises(shards.RecordError) as caught:
            shards.read_record(self.path)

        self.assertIn("기록 파일이 없다", str(caught.exception))
        self.assertIn(str(self.path), str(caught.exception))


def record_rows(*rows):
    return [shards.RecordRow(*(row.split()[:3] + [tuple(row.split()[3:])])) for row in rows]


class RecordClosureTest(unittest.TestCase):
    def test_a_test_row_without_ancestors_breaks_the_closure(self):
        problems = shards.record_closure(record_rows("test leaf SUCCESS p.A", "suite composite SUCCESS p.A"))

        self.assertEqual(1, len(problems), problems)
        self.assertIn("p.A", problems[0])

    def test_a_root_that_is_not_a_top_level_suite_breaks_the_closure_but_repeated_neighbour_names_do_not(self):
        cut_after_two = record_rows(
            "test leaf SUCCESS p.Outer$Base$Checks p.Outer$Base$Checks p.Outer$Variant",
            "suite composite SUCCESS p.Outer$Base$Checks p.Outer$Variant",
            "suite composite SUCCESS p.Outer$Variant p.Outer",
            "suite composite SUCCESS p.Outer",
            "test leaf SUCCESS p.Lost p.Lost p.NoSuite")
        repeated = record_rows(
            "test leaf SUCCESS p.Other p.Other p.Factory p.Factory",
            "suite composite SUCCESS p.Other p.Factory p.Factory",
            "suite composite SUCCESS p.Factory p.Factory",
            "test leaf SUCCESS p.Factory p.Factory",
            "suite composite SUCCESS p.Factory")

        problems = shards.record_closure(cut_after_two + repeated)

        self.assertEqual(2, len(problems), problems)
        self.assertIn("p.NoSuite", problems[0])
        self.assertIn("p.Outer$Variant", problems[1])


def record_lines(name, root=None, result="SKIPPED"):
    """root가 name을 낸 모양의 기록 줄(칸 목록): 개별 테스트 한 줄과 name부터 root까지의 suite 줄."""
    root = root or shards.outer_class(name)
    if name == root or name.startswith(root + "$"):
        parts = name[len(root):].split("$")[1:]
        suites = [root + "".join("$" + part for part in parts[:size]) for size in range(len(parts), -1, -1)]
    else:
        suites = [name, root]
    return [["test", "leaf", result, name] + suites] + [["suite", "composite", "SUCCESS"] + suites[index:]
                                                        for index in range(len(suites))]


def write_discovery(folder, *names, roots=None, extra=()):
    """이름마다 '건너뜀' 한 줄짜리 발견 결과 XML을 쓰고, 발견 기록 record.tsv를 쓴다.

    roots는 {이름: 뿌리 목록}이고, extra는 기록에 더할 줄이다.
    """
    lines = list(extra)
    for name in names:
        write_result(folder, name, cases=(("a()", "skip"),))
        for root in (roots or {}).get(name, [None]):
            lines += record_lines(name, root)
    write_record(Path(folder) / "record.tsv", *lines)


class DiscoveryCheckTest(unittest.TestCase):
    OUTER = {"com.a.One", "com.a.Two", "com.a.Helper"}

    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.discovered, self.results = self.root / "discovered", self.root / "results"
        write_discovery(self.discovered, "com.a.One", "com.a.Two$Left", "com.a.Two$Right")

    def check(self, results_dir=None):
        return shards.check_discovery(self.discovered, self.OUTER, results_dir)

    def test_a_sound_discovery_has_no_problems_and_gives_the_names_and_the_roots_of_each_name(self):
        found = self.check(self.results)

        self.assertEqual([], found.problems)
        self.assertEqual({"com.a.One", "com.a.Two$Left", "com.a.Two$Right"}, found.names)
        self.assertEqual({"com.a.Two"}, found.roots["com.a.Two$Left"])
        self.assertEqual({"com.a.One"}, found.roots["com.a.One"])

    def test_d1_a_missing_folder_no_results_or_no_testcases_is_a_problem(self):
        record = self.discovered / "record.tsv"
        for path in self.discovered.glob("TEST-*.xml"):
            path.unlink()
        self.assertEqual(["D1"], [problem[:2] for problem in self.check().problems])
        write_result(self.discovered, "com.a.Empty", cases=())
        self.assertEqual(["D1"], [problem[:2] for problem in self.check().problems])
        shutil.rmtree(str(self.discovered))
        self.assertFalse(record.exists())
        self.assertEqual(["D1"], [problem[:2] for problem in self.check().problems])

    def test_d2_results_in_the_discovery_folder_itself_or_a_link_to_it_is_a_problem(self):
        link = self.root / "link"
        os.symlink(str(self.discovered), str(link))

        for results in (self.discovered, link, Path(str(self.discovered) + "/.")):
            with self.subTest(results=results):
                self.assertEqual(["D2"], [problem[:2] for problem in self.check(results).problems])
        self.assertEqual([], self.check().problems)

    def test_d3_a_row_that_lost_its_class_name_is_reported_before_d4_and_only_as_d3(self):
        write_result(self.discovered, "Gradle Test Run :ciDiscoverTests", cases=(("ParamClass", "pass"),))

        problems = self.check().problems

        self.assertEqual(["D3"], [problem[:2] for problem in problems])
        self.assertIn("Gradle Test Run :ciDiscoverTests", problems[0])
        self.assertTrue(problems[0].endswith(shards.KNOWN_LIMITS), problems[0])

    def test_d4_a_discovered_row_that_was_not_skipped_is_a_problem(self):
        write_result(self.discovered, "com.a.One", cases=(("a()", "skip"), ("b()", "pass")))

        problems = self.check().problems

        self.assertEqual(["D4"], [problem[:2] for problem in problems])
        self.assertIn("com.a.One", problems[0])

    def test_d5_a_discovered_name_whose_outer_class_is_not_in_the_class_folder_is_a_problem(self):
        write_discovery(self.discovered, "com.a.One", "com.a.Two$Left", "com.a.Two$Right", "com.b.Lost$Inner")

        problems = self.check().problems

        self.assertEqual(["D5"], [problem[:2] for problem in problems])
        self.assertIn("com.b.Lost$Inner", problems[0])

    def test_d6_a_missing_or_malformed_record_is_a_problem(self):
        record = self.discovered / "record.tsv"
        for text in ("test\tleaf\n", None):
            with self.subTest(text=text):
                if text is None:
                    record.unlink()
                else:
                    record.write_text(text, encoding="utf-8")

                problems = self.check().problems

                self.assertEqual(["D6"], [problem[:2] for problem in problems])
                self.assertTrue(problems[0].endswith(shards.KNOWN_LIMITS), problems[0])

    def test_d6_a_discovered_name_missing_from_the_record_is_a_problem(self):
        write_result(self.discovered, "com.a.Helper", cases=(("a()", "skip"),))

        problems = self.check().problems

        self.assertEqual(["D6"], [problem[:2] for problem in problems])
        self.assertIn("com.a.Helper", problems[0])

    def test_d6_a_record_that_breaks_the_closure_is_a_problem(self):
        write_record(self.discovered / "record.tsv",
                     *(record_lines("com.a.One") + record_lines("com.a.Two$Left") + record_lines("com.a.Two$Right")),
                     "test leaf SKIPPED com.a.One")

        problems = self.check().problems

        self.assertEqual(["D6"], [problem[:2] for problem in problems])
        self.assertIn("com.a.One", problems[0])

    def test_d6_a_name_given_by_a_root_with_another_outer_class_is_a_problem(self):
        write_discovery(self.discovered, "com.a.One", "com.a.Two$Left", "com.a.Two$Right",
                        roots={"com.a.Two$Left": [None, "com.a.One"]})

        problems = self.check().problems

        self.assertEqual(["D6"], [problem[:2] for problem in problems])
        self.assertIn("com.a.One", problems[0])
        self.assertIn("com.a.Two$Left", problems[0])
        self.assertIn("@Nested", problems[0])
        self.assertTrue(problems[0].endswith(shards.KNOWN_LIMITS), problems[0])

    def test_d6_passes_own_roots_outer_roots_static_nested_roots_two_roots_in_one_outer_and_record_only_names(self):
        write_discovery(self.discovered, "com.a.One", "com.a.Two$Left", "com.a.Two$Right", "com.a.Two$Static",
                        "com.a.Helper$Base$Checks",
                        roots={"com.a.Two$Static": ["com.a.Two$Static"], "com.a.Helper$Base$Checks": ["com.a.Helper$Base"]},
                        extra=["test leaf SKIPPED com.a.Helper$Base$Checks com.a.Helper$Base$Checks com.a.Helper$Variant "
                               "com.a.Helper",
                               "suite composite SUCCESS com.a.Helper$Base$Checks com.a.Helper$Variant com.a.Helper",
                               "suite composite SUCCESS com.a.Helper$Variant com.a.Helper",
                               "suite composite SUCCESS com.a.Helper"])

        found = self.check()

        self.assertEqual([], found.problems)
        self.assertEqual({"com.a.Helper", "com.a.Helper$Base"}, found.roots["com.a.Helper$Base$Checks"])
        self.assertIn("com.a.Two", found.roots)
        self.assertNotIn("com.a.Two", found.names)


PUBLIC, INTERFACE, ABSTRACT, ANNOTATION = 0x0001, 0x0200, 0x0400, 0x2000


def class_file(name, super_name="java/lang/Object", interfaces=(), flags=PUBLIC, test=False, leading_constants=(),
               descriptors=()):
    """머리만 있는 최소 클래스 파일. 이름은 com/a/Foo 꼴이고, test면 @Test 서술자 Utf8을 상수 풀에 넣는다.
    descriptors의 문자열(예: Lcom/a/FastTest;)도 Utf8로 넣는다.

    leading_constants는 상수 풀 맨 앞에 넣을 (항목 바이트, 차지하는 칸 수) 목록이다.
    """
    pool = []
    next_index = [1]

    def add(entry, slots=1):
        pool.append(entry)
        next_index[0] += slots
        return next_index[0] - slots

    def utf8(text):
        data = text.encode()
        return add(b"\x01" + struct.pack(">H", len(data)) + data)

    def class_entry(text):
        return add(b"\x07" + struct.pack(">H", utf8(text)))

    for entry, slots in leading_constants:
        add(entry, slots)
    this_index, super_index = class_entry(name), class_entry(super_name)
    interface_indexes = [class_entry(interface) for interface in interfaces]
    if test:
        utf8("Lorg/junit/jupiter/api/Test;")
    for descriptor in descriptors:
        utf8(descriptor)
    return (b"\xca\xfe\xba\xbe" + struct.pack(">HHH", 0, 69, next_index[0]) + b"".join(pool)
            + struct.pack(">HHHH", flags, this_index, super_index, len(interface_indexes))
            + b"".join(struct.pack(">H", index) for index in interface_indexes) + struct.pack(">HHH", 0, 0, 0))


def write_class(root, name, **header):
    target = Path(root) / (name + ".class")
    target.parent.mkdir(parents=True, exist_ok=True)
    target.write_bytes(class_file(name, **header))


def write_jar(path, classes):
    """classes의 {이름(com/a/Foo 꼴): class_file 인자 dict}로 라이브러리 jar를 만든다."""
    with zipfile.ZipFile(str(path), "w") as jar:
        for name, header in classes.items():
            jar.writestr(name + ".class", class_file(name, **header))


class VerifyFixture(unittest.TestCase):
    """verify 시험의 공용 준비. 시험 메서드는 두지 않는다."""

    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.classes, self.sources, self.results = self.root / "classes", self.root / "sources", self.root / "results"
        self.assigned_file = self.root / "assigned.txt"
        self.weights = self.root / "weights.txt"
        self.weights.write_text("com.a.One 10\n", encoding="utf-8")
        self.classpath_file = self.root / "test-classpath.txt"
        self.classpath_file.write_text(str(self.classes) + "\n", encoding="utf-8")
        for name in ("One", "Other", "Two$Left", "Two$Right", "Two$1", "Two$Case2"):
            write_class(self.classes, "com/a/" + name, test=True)
        for name in ("Helper", "Two", "Two$Support"):
            write_class(self.classes, "com/a/" + name)
        for name in ("One", "Two", "Other"):
            target = self.sources / ("com/a/%s.java" % name)
            target.parent.mkdir(parents=True, exist_ok=True)
            target.write_text("class X {\n  @Test\n  void a() {}\n}\n", encoding="utf-8")
        self.assigned_file.write_text("com.a.Helper\ncom.a.One\ncom.a.Two\n", encoding="utf-8")
        write_result(self.results, "com.a.One", seconds=3.0)
        for nested in ("Two$Left", "Two$Right", "Two$Case2"):
            write_result(self.results, "com.a." + nested, seconds=1.0)

    def verify(self):
        return shards.verify_shard(1, 2, self.classes, self.sources, self.results, self.assigned_file, self.weights,
                                   self.classpath_file)

    def add_library(self, jar_name, classes):
        """jar를 만들어 classpath 파일 끝에 더한다."""
        jar = self.root / jar_name
        write_jar(jar, classes)
        with open(str(self.classpath_file), "a", encoding="utf-8") as lines:
            lines.write(str(jar) + "\n")

    def assign(self, *names):
        self.assigned_file.write_text("".join(name + "\n" for name in ("com.a.One", "com.a.Two") + names), encoding="utf-8")

    def write_source(self, name, text):
        target = self.sources / ("com/a/%s.java" % name)
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(text, encoding="utf-8")


class VerifyShardTest(VerifyFixture):
    def test_a_shard_that_ran_exactly_what_it_was_given_has_no_problems(self):
        self.assertEqual([], self.verify().problems)

    def test_a_class_that_ran_but_was_not_assigned_is_a_problem(self):
        write_result(self.results, "com.a.Other")

        problems = self.verify().problems

        self.assertEqual(1, len(problems))
        self.assertIn("com.a.Other", problems[0])

    def test_an_assigned_test_class_that_did_not_run_is_a_problem(self):
        (self.results / "TEST-com.a.One.xml").unlink()

        problems = self.verify().problems

        self.assertTrue(any("com.a.One" in problem for problem in problems))

    def test_b_and_d_problems_point_to_the_known_limits_in_the_adr(self):
        (self.results / "TEST-com.a.One.xml").unlink()
        (self.results / "TEST-com.a.Two$Right.xml").unlink()

        problems = self.verify().problems

        self.assertEqual(["(b)", "(d)"], sorted(problem[:3] for problem in problems))
        for problem in problems:
            self.assertTrue(problem.endswith("판정이 틀릴 수 있는 경우(알려진 한계)는 docs/adr/ci_lint/02_backend_test_shards.md 4절을 본다."),
                            problem)

    def test_an_assigned_test_class_whose_only_result_has_no_testcases_did_not_run(self):
        write_result(self.results, "com.a.One", cases=())

        problems = self.verify().problems

        self.assertEqual(1, len(problems))
        self.assertTrue(problems[0].startswith("(b)"))
        self.assertIn("com.a.One", problems[0])

    def test_a_shard_whose_only_result_has_no_testcases_ran_no_classes(self):
        for path in self.results.glob("*.xml"):
            path.unlink()
        write_result(self.results, "com.a.One", cases=())

        problems = self.verify().problems

        self.assertTrue(any(problem.startswith("(b)") and "com.a.One" in problem for problem in problems), problems)
        self.assertTrue(any(problem.startswith("(c)") for problem in problems), problems)

    def test_a_shard_that_ran_no_classes_is_a_problem(self):
        for path in self.results.glob("*.xml"):
            path.unlink()

        problems = self.verify().problems

        self.assertTrue(any("0개" in problem for problem in problems))

    def test_a_sibling_nested_test_class_without_a_result_is_a_problem_even_if_the_outer_class_has_results(self):
        (self.results / "TEST-com.a.Two$Right.xml").unlink()

        problems = self.verify().problems

        self.assertEqual(1, len(problems))
        self.assertIn("com.a.Two$Right", problems[0])

    def test_anonymous_classes_and_nested_classes_without_a_junit_annotation_need_no_result(self):
        # setUp의 Two$1(익명)과 Two$Support(주석 없음)에는 결과가 없는데도 문제가 없다.
        self.assertEqual([], self.verify().problems)
        self.assertFalse((self.results / "TEST-com.a.Two$1.xml").exists())


class VerifyInheritedTestsTest(VerifyFixture):
    def test_a_concrete_class_that_only_inherits_tests_from_an_abstract_parent_must_have_results(self):
        write_class(self.classes, "com/a/BaseTest", flags=PUBLIC | ABSTRACT, test=True)
        write_class(self.classes, "com/a/ChildTest", super_name="com/a/BaseTest")
        self.assign("com.a.ChildTest")

        problems = self.verify().problems

        self.assertEqual(1, len(problems))
        self.assertTrue(problems[0].startswith("(b)"))
        self.assertIn("com.a.ChildTest", problems[0])

    def test_a_concrete_class_that_only_inherits_tests_from_an_interface_must_have_results(self):
        write_class(self.classes, "com/a/ContractTest", flags=PUBLIC | INTERFACE | ABSTRACT, test=True)
        write_class(self.classes, "com/a/ImplTest", interfaces=("com/a/ContractTest",))
        self.assign("com.a.ImplTest")

        problems = self.verify().problems

        self.assertEqual(1, len(problems))
        self.assertTrue(problems[0].startswith("(b)"))
        self.assertIn("com.a.ImplTest", problems[0])

    def test_tests_inherited_through_two_levels_of_ancestors_are_found(self):
        write_class(self.classes, "com/a/RootBaseTest", flags=PUBLIC | ABSTRACT, test=True)
        write_class(self.classes, "com/a/MiddleBaseTest", super_name="com/a/RootBaseTest", flags=PUBLIC | ABSTRACT)
        write_class(self.classes, "com/a/LeafTest", super_name="com/a/MiddleBaseTest")
        self.assign("com.a.LeafTest")

        problems = self.verify().problems

        self.assertEqual(1, len(problems))
        self.assertIn("com.a.LeafTest", problems[0])

    def test_abstract_classes_and_interfaces_with_tests_need_no_results_of_their_own(self):
        write_class(self.classes, "com/a/BaseTest", flags=PUBLIC | ABSTRACT, test=True)
        write_class(self.classes, "com/a/ContractTest", flags=PUBLIC | INTERFACE | ABSTRACT, test=True)
        self.assign("com.a.BaseTest", "com.a.ContractTest")

        self.assertEqual([], self.verify().problems)

    def test_an_interface_whose_source_has_tests_needs_no_result_when_its_implementation_ran(self):
        self.write_source("RepositoryContract", "interface RepositoryContract {\n@Test\ndefault void a() {}\n}\n")
        write_class(self.classes, "com/a/RepositoryContract", flags=PUBLIC | INTERFACE | ABSTRACT, test=True)
        write_class(self.classes, "com/a/RepositoryImplTest", interfaces=("com/a/RepositoryContract",))
        write_result(self.results, "com.a.RepositoryImplTest")
        self.assign("com.a.RepositoryContract", "com.a.RepositoryImplTest")

        self.assertEqual([], self.verify().problems)

    def test_an_abstract_class_the_source_pattern_misses_needs_no_result_of_its_own(self):
        self.write_source("NonSealedBaseTest", "public abstract non-sealed class NonSealedBaseTest {\n@Test\nvoid a() {}\n}\n")
        write_class(self.classes, "com/a/NonSealedBaseTest", flags=PUBLIC | ABSTRACT, test=True)
        self.assign("com.a.NonSealedBaseTest")

        self.assertEqual([], self.verify().problems)

    def test_a_composed_annotation_whose_source_has_test_at_a_line_start_needs_no_result(self):
        self.write_source("FastTest", "@Target(METHOD)\n@Test\npublic @interface FastTest {\n}\n")
        write_class(self.classes, "com/a/FastTest", flags=PUBLIC | INTERFACE | ABSTRACT | ANNOTATION, test=True)
        self.assign("com.a.FastTest")

        self.assertEqual([], self.verify().problems)

    def test_a_concrete_class_with_tests_only_in_its_source_must_have_results(self):
        self.write_source("SourceOnlyTest", "class SourceOnlyTest {\n@Test\nvoid a() {}\n}\n")
        write_class(self.classes, "com/a/SourceOnlyTest")
        self.assign("com.a.SourceOnlyTest")

        problems = self.verify().problems

        self.assertEqual(1, len(problems))
        self.assertTrue(problems[0].startswith("(b)"))
        self.assertIn("com.a.SourceOnlyTest", problems[0])

    def test_a_source_test_class_without_a_class_file_must_have_results(self):
        self.write_source("NoClassFileTest", "class NoClassFileTest {\n@Test\nvoid a() {}\n}\n")
        self.assign("com.a.NoClassFileTest")

        problems = self.verify().problems

        self.assertEqual(1, len(problems))
        self.assertTrue(problems[0].startswith("(b)"))
        self.assertIn("com.a.NoClassFileTest", problems[0])

    def test_class_files_that_cannot_be_read_fail_verification_and_are_named(self):
        (self.classes / "com/a/NotAClass.class").write_bytes(b"not a class file")
        (self.classes / "com/a/CutShort.class").write_bytes(class_file("com/a/CutShort", test=True)[:20])
        (self.classes / "com/a/BrokenBaseTest.class").write_bytes(b"\xca\xfe\xba\xbe\x00")
        write_class(self.classes, "com/a/OnBrokenBaseTest", super_name="com/a/BrokenBaseTest")
        self.assign("com.a.NotAClass", "com.a.CutShort", "com.a.OnBrokenBaseTest")

        problems = self.verify().problems

        for name in ("com.a.NotAClass", "com.a.CutShort", "com.a.BrokenBaseTest"):
            self.assertTrue(any(name in problem for problem in problems), (name, problems))

    def test_nested_classes_follow_the_same_rule_inherited_tests_count_and_abstract_ones_need_no_result(self):
        write_class(self.classes, "com/a/BaseTest", flags=PUBLIC | ABSTRACT, test=True)
        write_class(self.classes, "com/a/Two$Inherits", super_name="com/a/BaseTest")
        write_class(self.classes, "com/a/Two$AbstractCase", flags=PUBLIC | ABSTRACT, test=True)

        problems = self.verify().problems

        self.assertEqual(1, len(problems))
        self.assertTrue(problems[0].startswith("(d)"))
        self.assertIn("com.a.Two$Inherits", problems[0])
        self.assertNotIn("com.a.Two$AbstractCase", problems[0])

    def test_the_summary_counts_classes_with_inherited_tests_in_e(self):
        write_class(self.classes, "com/a/BaseTest", flags=PUBLIC | ABSTRACT, test=True)
        write_class(self.classes, "com/a/ChildTest", super_name="com/a/BaseTest")
        write_result(self.results, "com.a.ChildTest")
        self.assign("com.a.ChildTest")

        report = self.verify()

        self.assertEqual([], report.problems)
        self.assertIn("| 테스트가 있는 바깥 클래스(E) | 3 |", report.summary)

    def test_every_constant_pool_kind_is_skipped_by_its_size_and_long_and_double_take_two_slots(self):
        constants = [(bytes([tag]) + bytes(size), 2 if tag in (5, 6) else 1)
                     for tag, size in ((3, 4), (4, 4), (5, 8), (6, 8), (8, 2), (9, 4), (10, 4), (11, 4), (12, 4),
                                       (15, 3), (16, 2), (17, 4), (18, 4), (19, 2), (20, 2))]
        write_class(self.classes, "com/a/BaseTest", flags=PUBLIC | ABSTRACT, test=True, leading_constants=constants)
        write_class(self.classes, "com/a/ChildTest", super_name="com/a/BaseTest", leading_constants=constants)
        self.assign("com.a.ChildTest")

        problems = self.verify().problems

        self.assertEqual(1, len(problems))
        self.assertTrue(problems[0].startswith("(b)"))
        self.assertIn("com.a.ChildTest", problems[0])

    def test_a_class_that_only_uses_a_composed_test_annotation_must_have_results(self):
        write_class(self.classes, "com/a/FastTest", flags=PUBLIC | INTERFACE | ABSTRACT | ANNOTATION, test=True)
        write_class(self.classes, "com/a/FastUserTest", descriptors=("Lcom/a/FastTest;",))
        self.assign("com.a.FastUserTest")

        problems = self.verify().problems

        self.assertEqual(1, len(problems))
        self.assertTrue(problems[0].startswith("(b)"))
        self.assertIn("com.a.FastUserTest", problems[0])

    def test_a_class_that_only_uses_a_two_level_composed_test_annotation_must_have_results(self):
        write_class(self.classes, "com/a/FastTest", flags=PUBLIC | INTERFACE | ABSTRACT | ANNOTATION, test=True)
        write_class(self.classes, "com/a/Slow", flags=PUBLIC | INTERFACE | ABSTRACT | ANNOTATION,
                    descriptors=("Lcom/a/FastTest;",))
        write_class(self.classes, "com/a/SlowUserTest", descriptors=("Lcom/a/Slow;",))
        self.assign("com.a.SlowUserTest")

        problems = self.verify().problems

        self.assertEqual(1, len(problems))
        self.assertTrue(problems[0].startswith("(b)"))
        self.assertIn("com.a.SlowUserTest", problems[0])

    def test_a_plain_class_holding_a_test_annotation_name_does_not_make_its_users_test_classes(self):
        write_class(self.classes, "com/a/TestingHelper", test=True)
        write_class(self.classes, "com/a/UsesHelper", descriptors=("Lcom/a/TestingHelper;",))
        self.assign("com.a.UsesHelper")

        self.assertEqual([], self.verify().problems)

    def test_a_nested_class_that_only_uses_a_composed_test_annotation_must_have_results(self):
        write_class(self.classes, "com/a/FastTest", flags=PUBLIC | INTERFACE | ABSTRACT | ANNOTATION, test=True)
        write_class(self.classes, "com/a/Two$Fast", descriptors=("Lcom/a/FastTest;",))

        problems = self.verify().problems

        self.assertEqual(1, len(problems))
        self.assertTrue(problems[0].startswith("(d)"))
        self.assertIn("com.a.Two$Fast", problems[0])

    def test_a_class_that_only_inherits_tests_from_an_abstract_parent_in_a_library_jar_must_have_results(self):
        self.add_library("kit.jar", {"org/kit/CompatibilityKit": {"flags": PUBLIC | ABSTRACT, "test": True}})
        write_class(self.classes, "com/a/KitTest", super_name="org/kit/CompatibilityKit")
        self.assign("com.a.KitTest")

        problems = self.verify().problems

        self.assertEqual(1, len(problems))
        self.assertTrue(problems[0].startswith("(b)"))
        self.assertIn("com.a.KitTest", problems[0])

    def test_a_class_that_only_inherits_tests_from_an_interface_in_a_library_jar_must_have_results(self):
        self.add_library("kit.jar", {"org/kit/ContractKit": {"flags": PUBLIC | INTERFACE | ABSTRACT, "test": True}})
        write_class(self.classes, "com/a/ContractKitTest", interfaces=("org/kit/ContractKit",))
        self.assign("com.a.ContractKitTest")

        problems = self.verify().problems

        self.assertEqual(1, len(problems))
        self.assertTrue(problems[0].startswith("(b)"))
        self.assertIn("com.a.ContractKitTest", problems[0])

    def test_a_class_that_only_uses_a_composed_test_annotation_from_a_library_jar_must_have_results(self):
        self.add_library("kit.jar", {"org/kit/KitTest": {"flags": PUBLIC | INTERFACE | ABSTRACT | ANNOTATION, "test": True}})
        write_class(self.classes, "com/a/KitUserTest", descriptors=("Lorg/kit/KitTest;",))
        self.assign("com.a.KitUserTest")

        problems = self.verify().problems

        self.assertEqual(1, len(problems))
        self.assertTrue(problems[0].startswith("(b)"))
        self.assertIn("com.a.KitUserTest", problems[0])

    def test_a_class_that_only_uses_a_two_level_composed_test_annotation_from_library_jars_must_have_results(self):
        self.add_library("outer.jar", {"org/kit/SlowKit": {"flags": PUBLIC | INTERFACE | ABSTRACT | ANNOTATION,
                                                           "descriptors": ("Lorg/base/BaseKitTest;",)}})
        self.add_library("base.jar", {"org/base/BaseKitTest": {"flags": PUBLIC | INTERFACE | ABSTRACT | ANNOTATION,
                                                               "test": True}})
        write_class(self.classes, "com/a/SlowKitUserTest", descriptors=("Lorg/kit/SlowKit;",))
        self.assign("com.a.SlowKitUserTest")

        problems = self.verify().problems

        self.assertEqual(1, len(problems))
        self.assertTrue(problems[0].startswith("(b)"))
        self.assertIn("com.a.SlowKitUserTest", problems[0])

    def test_a_helper_whose_library_parent_has_no_test_annotation_needs_no_result(self):
        self.add_library("spring.jar", {"org/spring/ApplicationContextInitializer": {"flags": PUBLIC | ABSTRACT}})
        write_class(self.classes, "com/a/ContextHelper", super_name="org/spring/ApplicationContextInitializer")
        self.assign("com.a.ContextHelper")

        self.assertEqual([], self.verify().problems)

    def test_a_helper_whose_ancestor_is_not_on_the_classpath_needs_no_result(self):
        write_class(self.classes, "com/a/TreeHelper", super_name="com/sun/source/util/TreeScanner")
        self.assign("com.a.TreeHelper")

        self.assertEqual([], self.verify().problems)

    def test_a_broken_jar_on_the_classpath_fails_verification_and_is_named(self):
        broken = self.root / "broken.jar"
        broken.write_bytes(b"not a jar")
        with open(str(self.classpath_file), "a", encoding="utf-8") as lines:
            lines.write(str(broken) + "\n")
        write_class(self.classes, "com/a/KitTest", super_name="org/kit/CompatibilityKit")
        self.assign("com.a.KitTest")

        with self.assertRaises(ValueError) as raised:
            self.verify()

        self.assertIn(str(broken), str(raised.exception))

    def test_a_broken_class_file_inside_a_library_jar_fails_verification_and_is_named(self):
        jar = self.root / "cut.jar"
        with zipfile.ZipFile(str(jar), "w") as archive:
            archive.writestr("org/kit/CompatibilityKit.class", class_file("org/kit/CompatibilityKit", test=True)[:20])
        with open(str(self.classpath_file), "a", encoding="utf-8") as lines:
            lines.write(str(jar) + "\n")
        write_class(self.classes, "com/a/KitTest", super_name="org/kit/CompatibilityKit")
        self.assign("com.a.KitTest")

        with self.assertRaises(ValueError) as raised:
            self.verify()

        self.assertIn("org/kit/CompatibilityKit.class", str(raised.exception))

    def test_a_nested_class_that_only_inherits_tests_from_a_library_jar_parent_must_have_results(self):
        self.add_library("kit.jar", {"org/kit/CompatibilityKit": {"flags": PUBLIC | ABSTRACT, "test": True}})
        write_class(self.classes, "com/a/Two$Kit", super_name="org/kit/CompatibilityKit")

        problems = self.verify().problems

        self.assertEqual(1, len(problems))
        self.assertTrue(problems[0].startswith("(d)"))
        self.assertIn("com.a.Two$Kit", problems[0])

    def test_a_class_whose_library_parent_only_uses_a_library_composed_test_annotation_must_have_results(self):
        self.add_library("lib.jar", {
            "org/lib/LibTest": {"flags": PUBLIC | INTERFACE | ABSTRACT | ANNOTATION, "test": True},
            "org/lib/KitBase": {"flags": PUBLIC | ABSTRACT, "descriptors": ("Lorg/lib/LibTest;",)}})
        write_class(self.classes, "com/a/LibKitTest", super_name="org/lib/KitBase")
        self.assign("com.a.LibKitTest")

        problems = self.verify().problems

        self.assertEqual(1, len(problems))
        self.assertTrue(problems[0].startswith("(b)"))
        self.assertIn("com.a.LibKitTest", problems[0])

    def test_library_composed_annotations_that_annotate_each_other_are_resolved_through_the_cycle(self):
        self.add_library("lib.jar", {
            "org/lib/LoopA": {"flags": PUBLIC | INTERFACE | ABSTRACT | ANNOTATION, "descriptors": ("Lorg/lib/LoopB;",)},
            "org/lib/LoopB": {"flags": PUBLIC | INTERFACE | ABSTRACT | ANNOTATION, "test": True,
                              "descriptors": ("Lorg/lib/LoopA;",)},
            "org/lib/LoopKitBase": {"flags": PUBLIC | ABSTRACT, "descriptors": ("Lorg/lib/LoopA;",)}})
        write_class(self.classes, "com/a/LoopKitTest", super_name="org/lib/LoopKitBase")
        self.assign("com.a.LoopKitTest")

        problems = self.verify().problems

        self.assertEqual(1, len(problems))
        self.assertTrue(problems[0].startswith("(b)"))
        self.assertIn("com.a.LoopKitTest", problems[0])

    def test_ancestors_that_point_back_to_each_other_are_visited_once(self):
        write_class(self.classes, "com/a/LoopA", super_name="com/a/LoopB")
        write_class(self.classes, "com/a/LoopB", super_name="com/a/LoopA")
        self.assign("com.a.LoopA")

        self.assertEqual([], self.verify().problems)


class VerifyOuterClassTest(VerifyFixture):
    def test_an_outer_class_with_its_own_tests_must_have_its_own_result_even_if_a_nested_class_ran(self):
        write_class(self.classes, "com/a/Outer", test=True)
        write_class(self.classes, "com/a/Outer$Inner", test=True)
        write_result(self.results, "com.a.Outer$Inner")
        self.assign("com.a.Outer")

        problems = self.verify().problems

        self.assertEqual(1, len(problems))
        self.assertTrue(problems[0].startswith("(b)"))
        self.assertIn("com.a.Outer", problems[0])
        self.assertNotIn("com.a.Outer$Inner", problems[0])

    def test_an_outer_class_that_inherits_tests_must_have_its_own_result_even_if_a_nested_class_ran(self):
        write_class(self.classes, "com/a/BaseTest", flags=PUBLIC | ABSTRACT, test=True)
        write_class(self.classes, "com/a/Outer", super_name="com/a/BaseTest")
        write_class(self.classes, "com/a/Outer$Inner", test=True)
        write_result(self.results, "com.a.Outer$Inner")
        self.assign("com.a.Outer")

        problems = self.verify().problems

        self.assertEqual(1, len(problems))
        self.assertTrue(problems[0].startswith("(b)"))
        self.assertIn("com.a.Outer", problems[0])
        self.assertNotIn("com.a.Outer$Inner", problems[0])

    def test_an_outer_class_whose_tests_are_only_in_nested_classes_is_covered_by_a_nested_result(self):
        self.write_source("Outer", "class Outer {\n  @Nested\n  class Inner {\n    @Test\n    void a() {}\n  }\n}\n")
        write_class(self.classes, "com/a/Outer")
        write_class(self.classes, "com/a/Outer$Inner", test=True)
        write_result(self.results, "com.a.Outer$Inner")
        self.assign("com.a.Outer")

        self.assertEqual([], self.verify().problems)


class VerifySummaryTest(VerifyFixture):
    def test_summary_table_has_class_counts_nested_counts_test_counts_and_times(self):
        summary = self.verify().summary

        for expected in ("묶음 1/2", "| 전체 클래스(U) | 4 |", "| 묶음 크기의 합 | 4 |", "| 배정(A) | 3 |",
                         "| 테스트가 있는 바깥 클래스(E) | 2 |", "| 실행(X) | 2 |",
                         "| 중첩 테스트 클래스 | 3 (실행 3) |", "| 테스트 건수 | 통과 4, 실패 0, 건너뜀 0 |",
                         "| 예측 초 | 11.0 |", "| 실측 초 | 6.0 |", "| 실측÷예측 | 0.55 |"):
            self.assertIn(expected, summary)

    def test_failed_tests_are_listed_as_class_greater_than_name_without_failing_verification(self):
        write_result(self.results, "com.a.One", cases=(("ok", "pass"), ("bad", "fail")), seconds=3.0)

        report = self.verify()

        self.assertEqual([], report.problems)
        self.assertIn("com.a.One > bad", report.summary)
        self.assertIn("실패 1", report.summary)

    def test_a_ratio_above_one_point_three_or_below_zero_point_seven_warns(self):
        self.assertEqual(1, len(self.verify().warnings))
        self.assertIn("0.55", self.verify().warnings[0])
        self.assertTrue(self.verify().warnings[0].startswith("::warning::"))

        self.weights.write_text("com.a.One 2\n", encoding="utf-8")
        slow = self.verify().warnings

        self.assertEqual(1, len(slow))
        self.assertIn("2.00", slow[0])

    def test_the_two_boundaries_themselves_do_not_warn(self):
        self.weights.write_text("com.a.One 4\n", encoding="utf-8")

        write_result(self.results, "com.a.One", seconds=3.5)
        self.assertEqual([], self.verify().warnings)

        write_result(self.results, "com.a.One", seconds=0.5)
        self.assertEqual([], self.verify().warnings)

        write_result(self.results, "com.a.One", seconds=3.0)
        self.assertEqual([], self.verify().warnings)


class WeightsCommandTest(unittest.TestCase):
    def entries(self, seconds):
        return [line for line in shards.render_weights(seconds).splitlines() if line and not line.startswith("#")]

    def test_only_classes_with_ten_or_more_raw_seconds_are_listed_and_ten_exactly_is_in(self):
        entries = self.entries({"com.a.Nine": 9.99, "com.a.Ten": 10.0, "com.a.Big": 150.2})

        self.assertEqual(["com.a.Big 150", "com.a.Ten 10"], entries)

    def test_order_follows_raw_seconds_even_when_rounded_values_are_equal_then_names(self):
        entries = self.entries({"com.a.B": 32.94, "com.a.A": 33.17, "com.a.D": 20.0, "com.a.C": 20.0})

        self.assertEqual(["com.a.A 33", "com.a.B 33", "com.a.C 20", "com.a.D 20"], entries)

    def test_seconds_are_rounded_half_up_to_integers(self):
        entries = self.entries({"com.a.Up": 10.5, "com.a.Down": 10.49})

        self.assertEqual(["com.a.Up 11", "com.a.Down 10"], entries)

    def test_unlisted_classes_are_summarised_by_average_in_comments(self):
        text = shards.render_weights({
            "com.a.Slow": 50.0,
            "com.a.OneIntegrationTest": 2.0, "com.a.TwoIntegrationTest": 3.0,
            "com.a.UnitTest": 0.4, "com.a.OtherTest": 0.6, "com.a.ThirdTest": 0.5,
        })
        comments = [line for line in text.splitlines() if line.startswith("#")]

        self.assertTrue(any("통합 테스트 2개" in line and "2.50초" in line for line in comments))
        self.assertTrue(any("그 밖 3개" in line and "0.50초" in line for line in comments))
        self.assertTrue(comments[0].startswith("# CI 테스트 묶음 가중치"))

    def test_class_seconds_adds_nested_class_files_to_the_outer_class(self):
        with tempfile.TemporaryDirectory() as folder:
            write_result(folder, "com.a.Outer", seconds=6.0)
            write_result(folder, "com.a.Outer$Inner", seconds=4.5)
            write_result(folder, "com.a.Other", seconds=1.0)

            found = shards.class_seconds(folder)

        self.assertEqual({"com.a.Outer": 10.5, "com.a.Other": 1.0}, found)

    def test_weights_command_prints_the_file_and_fails_without_results(self):
        with tempfile.TemporaryDirectory() as folder:
            write_result(folder, "com.a.Slow", seconds=42.0)
            code, out = run_cli("weights", "--results", folder)
            self.assertEqual(0, code)
            self.assertIn("com.a.Slow 42", out)

        with tempfile.TemporaryDirectory() as empty:
            code, out = run_cli("weights", "--results", empty)
            self.assertEqual(1, code)
            self.assertIn("::error::", out)


class RepositoryWeightsFileTest(unittest.TestCase):
    """가중치 파일은 다시 만드는 값이라 클래스 수나 초를 고정하지 않고 모양만 본다."""

    @staticmethod
    def shape_problems(path):
        weights = shards.read_weights(path)
        problems = []
        if not weights:
            problems.append("가중치 줄이 하나도 없다")
        for name, weight in weights.items():
            if weight < 100:
                problems.append("10초 미만이다: %s" % name)
            if "$" in name:
                problems.append("바깥 클래스가 아니다: %s" % name)
        values = list(weights.values())
        if any(earlier < later for earlier, later in zip(values, values[1:])):
            problems.append("값이 줄어들기만 하지 않는다")
        return problems

    def problems_in(self, text):
        with tempfile.TemporaryDirectory() as folder:
            path = Path(folder) / "weights.txt"
            path.write_text(text, encoding="utf-8")
            return self.shape_problems(path)

    def test_the_committed_weight_file_is_readable_and_has_the_expected_shape(self):
        self.assertEqual([], self.shape_problems(shards.SCRIPTS_DIR / "ci_test_weights.txt"))

    def test_a_weight_below_ten_seconds_is_a_wrong_shape(self):
        self.assertTrue(self.problems_in("a.AIntegrationTest 5\n"))

    def test_a_nested_class_name_is_a_wrong_shape(self):
        self.assertTrue(self.problems_in("a.A$Inner 200\n"))

    def test_weights_that_grow_are_a_wrong_shape(self):
        self.assertTrue(self.problems_in("a.AIntegrationTest 100\na.BIntegrationTest 200\n"))

    def test_equal_weights_in_reverse_name_order_are_not_a_wrong_shape(self):
        self.assertEqual([], self.problems_in("a.BIntegrationTest 200\na.AIntegrationTest 200\n"))


GIT_REPOSITORY_VARIABLES = subprocess.run(["git", "rev-parse", "--local-env-vars"], check=True, stdout=subprocess.PIPE,
                                          universal_newlines=True).stdout.split()


def without_git_repository_variables(environment):
    """git hook처럼 GIT_DIR 등이 잡힌 곳에서 돌려도 다른 저장소를 보지 않게 저장소 지정 변수를 뺀 사본."""
    return dict((key, value) for key, value in environment.items() if key not in GIT_REPOSITORY_VARIABLES)


class GitRepo:
    """임시 git 저장소. 사용자·시스템 git 설정과 호출자의 저장소 지정 변수에 기대지 않는다(러너에는 전역 설정이 없다)."""

    def __init__(self, directory):
        self.path = Path(directory)
        self.path.mkdir(parents=True, exist_ok=True)
        self.env = dict(without_git_repository_variables(os.environ), GIT_CONFIG_GLOBAL="/dev/null", GIT_CONFIG_NOSYSTEM="1")
        self.git("init", "-q", "-b", "main")

    def git(self, *args):
        command = ["git", "-c", "user.name=tester", "-c", "user.email=tester@example.com",
                   "-c", "commit.gpgsign=false", "-c", "core.quotepath=true", *args]
        done = subprocess.run(command, cwd=self.path, env=self.env, check=True,
                              stdout=subprocess.PIPE, stderr=subprocess.PIPE, universal_newlines=True)
        return done.stdout.strip()

    def write(self, relative, text="x\n"):
        target = self.path / relative
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(text, encoding="utf-8")

    def commit(self, message):
        self.git("add", "-A")
        self.git("commit", "-q", "-m", message)
        return self.git("rev-parse", "HEAD")

    def merge_pull_request(self, branch):
        """PR head(branch)를 main에 합친 병합 커밋을 만들고 PR head sha를 돌려준다. GitHub의 pull_request 병합 커밋을 흉내 낸다."""
        head = self.git("rev-parse", branch)
        self.git("merge", "-q", "--no-ff", "-m", "merge", branch)
        return head


class IsolatedGitTestCase(unittest.TestCase):
    """detect_changes가 읽는 os.environ에서 저장소 지정 변수를 뺀다. 시험 메서드는 두지 않는다."""

    def setUp(self):
        patcher = mock.patch.dict(os.environ, without_git_repository_variables(os.environ), clear=True)
        patcher.start()
        self.addCleanup(patcher.stop)


class DetectChangesTest(IsolatedGitTestCase):
    def setUp(self):
        super().setUp()
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.repo = GitRepo(self.temp.name)
        self.repo.write("backend/build.gradle")
        self.repo.write("frontend/src/App.jsx")
        self.repo.commit("base")
        self.repo.git("checkout", "-q", "-b", "feature")

    def merged_pull_request(self):
        self.repo.git("checkout", "-q", "main")
        return self.repo.merge_pull_request("feature")

    def test_merge_commit_that_only_changes_frontend_files_is_backend_false(self):
        self.repo.write("frontend/src/App.jsx", "changed\n")
        self.repo.write("frontend/src/New.jsx")
        self.repo.commit("frontend only")
        head = self.merged_pull_request()

        backend, reason = shards.detect_changes("pull_request", head, self.repo.path)

        self.assertFalse(backend)
        self.assertIn("2", reason)

    def test_backend_is_true_when_the_pull_request_also_changes_a_backend_file(self):
        self.repo.write("frontend/src/App.jsx", "changed\n")
        self.repo.write("backend/build.gradle", "changed\n")
        self.repo.commit("both")
        head = self.merged_pull_request()

        backend, reason = shards.detect_changes("pull_request", head, self.repo.path)

        self.assertTrue(backend)
        self.assertIn("backend/build.gradle", reason)

    def test_changes_that_main_made_after_the_branch_point_do_not_count(self):
        self.repo.write("frontend/src/App.jsx", "changed\n")
        self.repo.commit("frontend only")
        self.repo.git("checkout", "-q", "main")
        self.repo.write("backend/build.gradle", "main moved\n")
        self.repo.commit("main moved on")
        head = self.repo.merge_pull_request("feature")

        backend, _ = shards.detect_changes("pull_request", head, self.repo.path)

        self.assertFalse(backend)

    def test_a_file_moved_from_backend_to_frontend_counts_as_a_backend_change(self):
        self.repo.git("mv", "backend/build.gradle", "frontend/build.gradle")
        self.repo.commit("move")
        head = self.merged_pull_request()

        backend, reason = shards.detect_changes("pull_request", head, self.repo.path)

        self.assertTrue(backend)
        self.assertIn("backend/build.gradle", reason)

    def test_korean_file_names_under_frontend_are_read_as_plain_paths(self):
        self.repo.write("frontend/src/한글 화면.jsx")
        self.repo.commit("korean")
        head = self.merged_pull_request()

        backend, _ = shards.detect_changes("pull_request", head, self.repo.path)

        self.assertFalse(backend)

    def test_a_directory_that_is_not_a_git_repository_runs_everything_and_says_why(self):
        with tempfile.TemporaryDirectory() as empty:
            backend, reason = shards.detect_changes("pull_request", HEAD_SHA, empty)

        self.assertTrue(backend)
        self.assertIn("오류", reason)

    def test_a_checkout_without_a_merge_commit_runs_everything(self):
        self.repo.write("frontend/src/App.jsx", "changed\n")
        head = self.repo.commit("frontend only, not merged")

        backend, reason = shards.detect_changes("pull_request", head, self.repo.path)

        self.assertTrue(backend)
        self.assertIn("부모", reason)


def run_test_classes(environment, *class_names):
    """이 파일의 시험 클래스를 주어진 환경의 새 프로세스에서 돌린다."""
    return subprocess.run([sys.executable, "-m", "unittest", "-q"] + ["test_ci_test_shards." + name for name in class_names],
                          cwd=str(Path(__file__).resolve().parent), env=environment,
                          stdout=subprocess.PIPE, stderr=subprocess.STDOUT, universal_newlines=True)


class CallerGitEnvironmentTest(unittest.TestCase):
    def test_git_tests_pass_when_the_caller_points_git_dir_at_another_repository(self):
        with tempfile.TemporaryDirectory() as folder:
            other = GitRepo(Path(folder) / "other")
            other.write("only.txt")
            other_head = other.commit("other repository")

            done = run_test_classes(dict(os.environ, GIT_DIR=str(other.path / ".git")), "DetectChangesTest", "ChangesCliTest")

            self.assertEqual(0, done.returncode, done.stdout)
            self.assertEqual(other_head, other.git("rev-parse", "HEAD"))
            self.assertEqual("1", other.git("rev-list", "--count", "--all"))


def run_cli(*arguments):
    """명령행처럼 main()을 부르고 (종료 코드, 표준출력)을 돌려준다."""
    out = io.StringIO()
    with contextlib.redirect_stdout(out):
        code = shards.main(list(arguments))
    return code, out.getvalue()


class ChangesCliTest(IsolatedGitTestCase):
    def setUp(self):
        super().setUp()
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.repo = GitRepo(Path(self.temp.name) / "repo")
        self.repo.write("backend/build.gradle")
        self.repo.write("frontend/App.jsx")
        self.repo.commit("base")
        self.repo.git("checkout", "-q", "-b", "feature")
        self.repo.write("frontend/App.jsx", "changed\n")
        self.repo.commit("frontend only")
        self.repo.git("checkout", "-q", "main")
        self.head = self.repo.merge_pull_request("feature")
        self.output_file = Path(self.temp.name) / "github_output"
        self.summary_file = Path(self.temp.name) / "summary.md"

    def run_changes(self, with_files=True, event="pull_request"):
        environment = {"GITHUB_OUTPUT": str(self.output_file), "GITHUB_STEP_SUMMARY": str(self.summary_file)} if with_files else {}
        with mock.patch.dict(os.environ, environment):
            if not with_files:
                os.environ.pop("GITHUB_OUTPUT", None)
                os.environ.pop("GITHUB_STEP_SUMMARY", None)
            return run_cli("changes", "--event", event, "--head-sha", self.head, "--repo-dir", str(self.repo.path))

    def test_changes_command_appends_backend_value_to_github_output_prints_it_and_writes_the_summary(self):
        code, out = self.run_changes()

        self.assertEqual(0, code)
        self.assertEqual("backend=false\n", self.output_file.read_text(encoding="utf-8"))
        self.assertIn("backend=false", out)
        summary = self.summary_file.read_text(encoding="utf-8")
        self.assertIn("false", summary)
        self.assertIn("frontend/", summary)

    def test_changes_command_keeps_existing_github_output_lines(self):
        self.output_file.write_text("other=1\n", encoding="utf-8")

        self.run_changes()

        self.assertEqual("other=1\nbackend=false\n", self.output_file.read_text(encoding="utf-8"))

    def test_changes_command_only_prints_when_github_files_are_not_set(self):
        code, out = self.run_changes(with_files=False)

        self.assertEqual(0, code)
        self.assertIn("backend=false", out)
        self.assertFalse(self.output_file.exists())

    def test_changes_command_outputs_true_with_exit_zero_for_a_push_event(self):
        code, out = self.run_changes(event="push")

        self.assertEqual(0, code)
        self.assertIn("backend=true", out)
        self.assertEqual("backend=true\n", self.output_file.read_text(encoding="utf-8"))

    def test_changes_command_exits_one_when_the_output_file_cannot_be_written(self):
        self.output_file.mkdir()

        code, out = self.run_changes()

        self.assertEqual(1, code)
        self.assertIn("GITHUB_OUTPUT", out)


class IncludesCliTest(PlanFixture):
    def run_includes(self, shard, count, weights=None):
        self.out = self.root / "out"
        return run_cli("includes", "--shard", str(shard), "--of", str(count),
                       "--classes-dir", str(self.classes), "--sources-dir", str(self.sources),
                       "--weights", str(weights or self.weights), "--out-dir", str(self.out))

    def test_includes_command_writes_patterns_and_assigned_classes_and_reports_sizes(self):
        code, out = self.run_includes(2, 2)

        self.assertEqual(0, code)
        self.assertEqual(
            "\n".join(shards.gradle_patterns(["com.a.Four", "com.a.Helper", "com.a.One", "com.a.ThreeIntegrationTest"])) + "\n",
            (self.out / "includes.txt").read_text(encoding="utf-8"))
        self.assertEqual("com.a.Four\ncom.a.Helper\ncom.a.One\ncom.a.ThreeIntegrationTest\n",
                         (self.out / "assigned.txt").read_text(encoding="utf-8"))
        self.assertIn("1, 4", out)

    def test_includes_command_prints_weight_warnings_but_still_succeeds(self):
        self.weights.write_text("com.a.Gone 50\n", encoding="utf-8")

        code, out = self.run_includes(1, 2)

        self.assertEqual(0, code)
        self.assertIn("::warning::", out)
        self.assertIn("com.a.Gone", out)

    def test_includes_command_exits_one_with_the_reason_and_writes_nothing_when_planning_fails(self):
        code, out = self.run_includes(3, 2)

        self.assertEqual(1, code)
        self.assertIn("1~2", out)
        self.assertFalse((self.out / "includes.txt").exists())

    def test_includes_command_exits_one_when_the_weight_file_is_malformed_or_missing(self):
        bad = self.root / "bad.txt"
        bad.write_text("com.a.Foo\n", encoding="utf-8")

        self.assertEqual(1, self.run_includes(1, 2, weights=bad)[0])
        self.assertEqual(1, self.run_includes(1, 2, weights=self.root / "none.txt")[0])


class VerifyCliTest(VerifyFixture):
    def run_verify(self, assigned=None, classpath=None):
        summary = self.root / "summary.md"
        with mock.patch.dict(os.environ, {"GITHUB_STEP_SUMMARY": str(summary)}):
            code, out = run_cli("verify", "--shard", "1", "--of", "2", "--classes-dir", str(self.classes),
                                "--sources-dir", str(self.sources), "--results-dir", str(self.results),
                                "--assigned", str(assigned or self.assigned_file), "--weights", str(self.weights),
                                "--classpath", str(classpath or self.classpath_file))
        return code, out, summary

    def test_verify_command_prints_and_saves_the_summary_and_exits_zero_when_everything_matches(self):
        code, out, summary = self.run_verify()

        self.assertEqual(0, code)
        self.assertIn("| 실행(X) | 2 |", out)
        self.assertIn("| 실행(X) | 2 |", summary.read_text(encoding="utf-8"))
        self.assertIn("::warning::", out)

    def test_verify_command_exits_one_and_prints_each_problem_when_a_class_did_not_run(self):
        (self.results / "TEST-com.a.One.xml").unlink()

        code, out, _ = self.run_verify()

        self.assertEqual(1, code)
        self.assertIn("::error::", out)
        self.assertIn("com.a.One", out)

    def test_verify_command_does_not_fail_just_because_a_test_failed(self):
        write_result(self.results, "com.a.One", cases=(("bad", "fail"),), seconds=3.0)

        code, out, _ = self.run_verify()

        self.assertEqual(0, code)
        self.assertIn("com.a.One > bad", out)

    def test_verify_command_exits_one_and_says_why_when_the_classpath_file_is_missing(self):
        code, out, _ = self.run_verify(classpath=self.root / "none.txt")

        self.assertEqual(1, code)
        self.assertIn("::error::", out)
        self.assertIn("classpath 파일이 없다", out)
        self.assertIn(str(self.root / "none.txt"), out)

    def test_verify_command_exits_one_and_says_why_when_the_classpath_file_is_empty(self):
        empty = self.root / "empty-classpath.txt"
        empty.write_text("\n", encoding="utf-8")

        code, out, _ = self.run_verify(classpath=empty)

        self.assertEqual(1, code)
        self.assertIn("::error::", out)
        self.assertIn("classpath 파일이 비었다", out)

    def test_verify_command_exits_one_and_names_a_jar_on_the_classpath_that_does_not_exist(self):
        gone = self.root / "gone.jar"
        with open(str(self.classpath_file), "a", encoding="utf-8") as lines:
            lines.write(str(gone) + "\n")

        code, out, _ = self.run_verify()

        self.assertEqual(1, code)
        self.assertIn("::error::", out)
        self.assertIn(str(gone), out)

    def test_verify_command_skips_a_folder_on_the_classpath_that_does_not_exist(self):
        with open(str(self.classpath_file), "a", encoding="utf-8") as lines:
            lines.write(str(self.root / "resources/test") + "\n")

        code, out, _ = self.run_verify()

        self.assertEqual(0, code, out)

    def test_verify_command_exits_one_when_the_assigned_file_is_missing(self):
        code, out, _ = self.run_verify(assigned=self.root / "none.txt")

        self.assertEqual(1, code)
        self.assertIn("::error::", out)


class GateCliTest(unittest.TestCase):
    def test_gate_command_exits_zero_on_success_and_one_on_failure_and_prints_the_reason(self):
        code, out = run_cli("gate", "--changes", "success", "--backend", "false", "--shards", "skipped")
        self.assertEqual(0, code)
        self.assertIn("frontend", out)

        code, out = run_cli("gate", "--changes", "success", "--backend", "true", "--shards", "cancelled")
        self.assertEqual(1, code)
        self.assertIn("cancelled", out)

    def test_gate_command_appends_its_reason_to_the_step_summary(self):
        with tempfile.TemporaryDirectory() as folder:
            summary = Path(folder) / "summary.md"
            with mock.patch.dict(os.environ, {"GITHUB_STEP_SUMMARY": str(summary)}):
                run_cli("gate", "--changes", "success", "--backend", "true", "--shards", "cancelled")

            self.assertEqual("### backend-test 판정\n\n" + shards.judge_gate("success", "true", "cancelled")[1] + "\n",
                             summary.read_text(encoding="utf-8"))


class CallerGithubFilesTest(unittest.TestCase):
    def test_cli_tests_do_not_write_to_the_callers_step_summary_or_output_file(self):
        with tempfile.TemporaryDirectory() as folder:
            summary, output = Path(folder) / "summary.md", Path(folder) / "output"
            summary.write_text("before\n", encoding="utf-8")
            output.write_text("before\n", encoding="utf-8")
            environment = dict(os.environ, GITHUB_STEP_SUMMARY=str(summary), GITHUB_OUTPUT=str(output))

            done = run_test_classes(environment, "GateCliTest", "ChangesCliTest", "IncludesCliTest", "VerifyCliTest",
                                    "WeightsCommandTest")

            self.assertEqual(0, done.returncode, done.stdout)
            self.assertEqual("before\n", summary.read_text(encoding="utf-8"))
            self.assertEqual("before\n", output.read_text(encoding="utf-8"))


if __name__ == "__main__":
    unittest.main()
