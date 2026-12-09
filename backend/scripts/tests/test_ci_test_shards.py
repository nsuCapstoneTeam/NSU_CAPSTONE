import contextlib
import importlib.util
import io
from pathlib import Path
import unittest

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


def run_cli(*arguments):
    """명령행처럼 main()을 부르고 (종료 코드, 표준출력)을 돌려준다."""
    out = io.StringIO()
    with contextlib.redirect_stdout(out):
        code = shards.main(list(arguments))
    return code, out.getvalue()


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
