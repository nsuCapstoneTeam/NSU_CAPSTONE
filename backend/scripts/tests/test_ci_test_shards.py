import contextlib
import importlib.util
import io
import os
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest import mock

spec = importlib.util.spec_from_file_location("ci_test_shards", Path(__file__).resolve().parents[1] / "ci_test_shards.py")
shards = importlib.util.module_from_spec(spec)
spec.loader.exec_module(shards)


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


class GitRepo:
    """임시 git 저장소. 사용자·시스템 git 설정에 기대지 않는다(러너에는 전역 설정이 없다)."""

    def __init__(self, directory):
        self.path = Path(directory)
        self.path.mkdir(parents=True, exist_ok=True)
        self.env = dict(os.environ, GIT_CONFIG_GLOBAL="/dev/null", GIT_CONFIG_NOSYSTEM="1")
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


class DetectChangesTest(unittest.TestCase):
    def setUp(self):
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


def run_cli(*arguments):
    """명령행처럼 main()을 부르고 (종료 코드, 표준출력)을 돌려준다."""
    out = io.StringIO()
    with contextlib.redirect_stdout(out):
        code = shards.main(list(arguments))
    return code, out.getvalue()


class ChangesCliTest(unittest.TestCase):
    def setUp(self):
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


class GateCliTest(unittest.TestCase):
    def test_gate_command_exits_zero_on_success_and_one_on_failure_and_prints_the_reason(self):
        code, out = run_cli("gate", "--changes", "success", "--backend", "false", "--shards", "skipped")
        self.assertEqual(0, code)
        self.assertIn("frontend", out)

        code, out = run_cli("gate", "--changes", "success", "--backend", "true", "--shards", "cancelled")
        self.assertEqual(1, code)
        self.assertIn("cancelled", out)


if __name__ == "__main__":
    unittest.main()
