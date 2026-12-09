#!/usr/bin/env python3
"""CI backend 테스트 묶음 도구 (ADR ci_lint/02). 표준 라이브러리만 쓰고 Python 3.9에서 돈다."""
import argparse
import os
import sys


def judge_gate(changes, backend, shards):
    """backend-test 집계 판정. (성공 여부, 한 줄 사유)를 돌려준다."""
    if changes == "success" and backend == "true" and shards == "success":
        return True, "전체를 돌았고 모든 묶음이 통과했다"
    if changes == "success" and backend == "false" and shards == "skipped":
        return True, "frontend/만 바꾼 PR이라 묶음을 건너뛰었다"
    return False, "backend-test 실패: changes=%s, backend='%s', backend-test-shard=%s" % (changes, backend, shards)


def append_step_summary(text):
    """GITHUB_STEP_SUMMARY가 있으면 거기에도 덧붙인다."""
    path = os.environ.get("GITHUB_STEP_SUMMARY")
    if path:
        with open(path, "a", encoding="utf-8") as summary:
            summary.write(text + "\n")


def run_gate(args):
    ok, reason = judge_gate(args.changes, args.backend, args.shards)
    print(reason)
    append_step_summary("### backend-test 판정\n\n" + reason)
    return 0 if ok else 1


def build_parser():
    parser = argparse.ArgumentParser(description="CI backend 테스트 묶음 도구")
    commands = parser.add_subparsers(dest="command", required=True)
    gate = commands.add_parser("gate", help="backend-test 집계 판정")
    gate.add_argument("--changes", required=True)
    gate.add_argument("--backend", required=True)
    gate.add_argument("--shards", required=True)
    gate.set_defaults(handler=run_gate)
    return parser


def main(argv=None):
    args = build_parser().parse_args(argv)
    return args.handler(args)


if __name__ == "__main__":
    sys.exit(main())
