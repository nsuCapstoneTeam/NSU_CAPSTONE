import argparse
import contextlib
import fnmatch
import importlib.util
import io
import json
from pathlib import Path
import unittest
from unittest import mock

spec = importlib.util.spec_from_file_location("reset_signup_limits", Path(__file__).resolve().parents[1] / "reset_signup_limits.py")
reset = importlib.util.module_from_spec(spec)
spec.loader.exec_module(reset)


class FakeRedis:
    def __init__(self):
        self.calls = []
        self.reservation = None
    def scan(self, pattern):
        if pattern.startswith("signup:session:"):
            return ["reservation"] if self.reservation else []
        return ["selected"]
    def run(self, *command):
        self.calls.append(command)
        return self.reservation if command[0] == "GET" else len(command) - 1


class KeyedRedis:
    """SCAN이 패턴에 맞는 키만 돌려주고 UNLINK가 그 키를 지우는 가짜."""
    def __init__(self, keys):
        self.keys = set(keys)
    def scan(self, pattern):
        return [key for key in sorted(self.keys) if fnmatch.fnmatchcase(key, pattern)]
    def run(self, *command):
        assert command[0] == "UNLINK"
        removed = len(self.keys.intersection(command[1:]))
        self.keys.difference_update(command[1:])
        return removed


ACCOUNT = "01937a5e-8c2b-7e41-9a7d-4f1c2b3e5d6a"
IDENTITY_KEY = "user-request-limit:IDENTITY_VERIFICATION:" + ACCOUNT
OTHER_IDENTITY_KEY = "user-request-limit:IDENTITY_VERIFICATION:01937a5e-8c2b-7e41-9a7d-000000000000"
OTHER_BUDGET_KEY = "user-request-limit:PROFILE:" + ACCOUNT


def run_cli(redis, *arguments):
    """명령행처럼 main()을 부르고 (종료 코드, 표준출력, 표준에러, Redis 접속 시도 여부)를 돌려준다."""
    out, err = io.StringIO(), io.StringIO()
    with mock.patch.object(reset, "RedisCli", return_value=redis) as connect, \
            mock.patch("sys.argv", ["reset_signup_limits.py", *arguments]), \
            contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
        try:
            code = reset.main()
        except SystemExit as stopped:
            code = stopped.code
    return code, out.getvalue(), err.getvalue(), connect.called


class ResetLimitsTest(unittest.TestCase):
    def test_identity_verification_rejects_window_start_before_touching_redis_and_deletes_nothing(self):
        redis = KeyedRedis([IDENTITY_KEY, "signup:limit:v2:identity-verification:1794286800:" + ACCOUNT])
        before = set(redis.keys)
        code, _, err, connected = run_cli(redis, "--kind", "identity-verification", "--window-start",
                                          "2026-11-10T14:00:00+09:00", "--account", ACCOUNT, "--apply", "--quiesced")
        self.assertEqual(1, code)
        self.assertIn("--window-start", err)
        self.assertFalse(connected)
        self.assertEqual(before, redis.keys)
    def test_dry_run_never_deletes(self):
        redis = FakeRedis()
        self.assertEqual((1, 0), reset.reset(redis, "selected"))
        self.assertEqual([], redis.calls)
    def test_pending_compensation_prevents_deleting_fresh_counters(self):
        redis = FakeRedis()
        redis.reservation = '["selected", "unrelated"]'
        with self.assertRaises(ValueError):
            reset.reset(redis, "selected", True)
        self.assertFalse(any(command[0] == "UNLINK" for command in redis.calls))
    def test_window_requires_timezone_and_exact_alignment(self):
        self.assertEqual(1794236400, reset.window_start("destination", "2026-11-10T00:00:00+09:00"))
        self.assertEqual(reset.window_start("total-email", "2026-11-10T09:00:00+09:00"),
                         reset.window_start("total-email", "2026-11-10T00:00:00Z"))
        for invalid in ["2026-11-10T00:00:00", "2026-11-10T00:01:00+09:00", "2026-11-10T01:00:00+09:00"]:
            with self.assertRaises(ValueError): reset.window_start("destination", invalid)
    def test_hourly_window_alignment_uses_seoul_instead_of_input_offset(self):
        with self.assertRaises(ValueError):
            reset.window_start("ip", "2026-11-10T00:00:00+05:30")
        self.assertEqual(reset.window_start("ip", "2026-11-10T00:00:00Z"),
                         reset.window_start("ip", "2026-11-10T00:30:00+00:30"))
    def test_ipv6_uses_64_bits_and_ipv4_mapped_ipv6_matches_ipv4(self):
        self.assertEqual(reset.ip_digest("test", "2001:db8:1:2::1"), reset.ip_digest("test", "2001:db8:1:2::ffff"))
        self.assertEqual(reset.ip_digest("test", "192.0.2.1"), reset.ip_digest("test", "::ffff:192.0.2.1"))
    def test_identity_verification_account_deletes_only_that_accounts_key_without_a_window(self):
        redis = KeyedRedis([IDENTITY_KEY, OTHER_IDENTITY_KEY, OTHER_BUDGET_KEY])
        code, out, err, _ = run_cli(redis, "--kind", "identity-verification", "--account", ACCOUNT.upper(),
                                    "--apply", "--quiesced")
        self.assertEqual((0, ""), (code, err))
        self.assertEqual({OTHER_IDENTITY_KEY, OTHER_BUDGET_KEY}, redis.keys)
        self.assertIsNone(json.loads(out)["windowStart"])
    def test_identity_verification_without_account_or_all_accounts_is_rejected_and_deletes_nothing(self):
        redis = KeyedRedis([IDENTITY_KEY, OTHER_IDENTITY_KEY])
        code, _, err, connected = run_cli(redis, "--kind", "identity-verification", "--apply", "--quiesced")
        self.assertEqual(1, code)
        self.assertIn("--all-accounts", err)
        self.assertFalse(connected)
        self.assertEqual({IDENTITY_KEY, OTHER_IDENTITY_KEY}, redis.keys)
    def test_identity_verification_all_accounts_deletes_every_account_key_and_nothing_else(self):
        signup_key = "signup:limit:v2:login:1794286800:abc"
        redis = KeyedRedis([IDENTITY_KEY, OTHER_IDENTITY_KEY, OTHER_BUDGET_KEY, signup_key])
        code, _, err, _ = run_cli(redis, "--kind", "identity-verification", "--all-accounts", "--apply", "--quiesced")
        self.assertEqual((0, ""), (code, err))
        self.assertEqual({OTHER_BUDGET_KEY, signup_key}, redis.keys)
    def test_abbreviated_all_accounts_option_is_rejected_before_touching_redis_and_deletes_nothing(self):
        redis = KeyedRedis([IDENTITY_KEY, OTHER_IDENTITY_KEY])
        code, _, err, connected = run_cli(redis, "--kind", "identity-verification", "--all-account",
                                          "--apply", "--quiesced")
        self.assertNotEqual(0, code)
        self.assertIn("--all-account", err)
        self.assertFalse(connected)
        self.assertEqual({IDENTITY_KEY, OTHER_IDENTITY_KEY}, redis.keys)
    def test_account_together_with_all_accounts_is_rejected_and_deletes_nothing(self):
        redis = KeyedRedis([IDENTITY_KEY, OTHER_IDENTITY_KEY])
        for account in (ACCOUNT, ""):
            with self.subTest(account=account):
                code, _, err, connected = run_cli(redis, "--kind", "identity-verification", "--account", account,
                                                  "--all-accounts", "--apply", "--quiesced")
                self.assertNotEqual(0, code)
                self.assertIn("--all-accounts", err)
                self.assertFalse(connected)
                self.assertEqual({IDENTITY_KEY, OTHER_IDENTITY_KEY}, redis.keys)
    def test_all_accounts_is_only_for_identity_verification(self):
        redis = KeyedRedis(["signup:limit:v2:total-phone:1794236400:all"])
        code, _, err, connected = run_cli(redis, "--kind", "total-phone", "--window-start",
                                          "2026-11-10T00:00:00+09:00", "--all-accounts", "--apply", "--quiesced")
        self.assertEqual(1, code)
        self.assertIn("--all-accounts", err)
        self.assertFalse(connected)
    def test_other_kinds_still_require_window_start(self):
        code, _, err, connected = run_cli(KeyedRedis([]), "--kind", "total-phone")
        self.assertEqual(1, code)
        self.assertIn("--window-start", err)
        self.assertFalse(connected)
    def test_account_is_only_for_identity_verification_and_must_be_a_uuid(self):
        window = "2026-11-10T14:00:00+09:00"
        account = "01937a5e-8c2b-7e41-9a7d-4f1c2b3e5d6a"
        invalid = [
            argparse.Namespace(kind="identity-verification", window_start=None, account="not-a-uuid",
                               recipient=False, ip=False, channel=None),
            argparse.Namespace(kind="identity-verification", window_start=None, account="01937a5e8c2b7e419a7d4f1c2b3e5d6a",
                               recipient=False, ip=False, channel=None),
            argparse.Namespace(kind="identity-verification", window_start=None, account=account,
                               recipient=False, ip=True, channel=None),
            argparse.Namespace(kind="ip", window_start=window, account=account,
                               recipient=False, ip=False, channel=None),
        ]
        for args in invalid:
            with self.assertRaises(ValueError): reset.selection(args)
    def test_account_is_rejected_for_total_phone_so_it_cannot_clear_the_whole_server_counter(self):
        args = argparse.Namespace(kind="total-phone", window_start="2026-11-10T00:00:00+09:00",
                                  account="01937a5e-8c2b-7e41-9a7d-4f1c2b3e5d6a", recipient=False, ip=False, channel=None)
        with self.assertRaises(ValueError): reset.selection(args)
    def test_account_is_rejected_for_total_email_so_it_cannot_clear_the_whole_server_counter(self):
        args = argparse.Namespace(kind="total-email", window_start="2026-11-10T09:00:00+09:00",
                                  account="01937a5e-8c2b-7e41-9a7d-4f1c2b3e5d6a", recipient=False, ip=False, channel=None)
        with self.assertRaises(ValueError): reset.selection(args)
    def test_empty_account_is_rejected_instead_of_being_treated_as_omitted(self):
        windows = {"identity-verification": None,
                   "total-phone": "2026-11-10T00:00:00+09:00",
                   "total-email": "2026-11-10T09:00:00+09:00"}
        for kind, window in windows.items():
            with self.subTest(kind=kind):
                args = argparse.Namespace(kind=kind, window_start=window, account="",
                                          recipient=False, ip=False, channel=None)
                with self.assertRaises(ValueError): reset.selection(args)
    def test_email_strip_matches_java_and_phone_rejects_noncanonical_input(self):
        self.assertEqual("me@example.com", reset.normalized_recipient("email", "\u2000ME@example.com\t"))
        self.assertEqual("\u00a0me@example.com\u00a0", reset.normalized_recipient("email", "\u00a0ME@example.com\u00a0"))
        for phone in ["010-1234-5678", "+821012345678", " 01012345678"]:
            with self.assertRaises(ValueError): reset.normalized_recipient("phone", phone)


if __name__ == "__main__":
    unittest.main()
