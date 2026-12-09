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
