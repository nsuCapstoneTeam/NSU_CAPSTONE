#!/usr/bin/env python3
"""gradle-shapes의 build 결과를 ci_test_shards.py의 판정으로 읽는다. 사용법은 README.md에 있다."""
import argparse
from pathlib import Path
import sys
import tempfile

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parents[1]))
import ci_test_shards as shards  # noqa: E402


def main():
    parser = argparse.ArgumentParser(description="gradle-shapes 발견·실행 결과 판정")
    parser.add_argument("--run", action="store_true", help="test 작업 결과도 verify 판정((a)~(c), (e), (f))으로 읽는다")
    args = parser.parse_args()
    build = HERE / "build"
    classes, discovered = build / "classes/java/test", build / "ci-shard/discovered"
    outer = shards.list_classes(classes)[0]
    if not args.run:
        problems = shards.check_discovery(discovered, outer).problems
    else:
        with tempfile.TemporaryDirectory() as folder:
            assigned = Path(folder) / "assigned.txt"
            assigned.write_text("".join(name + "\n" for name in sorted(outer)), encoding="utf-8")
            problems = shards.verify_shard(1, 1, classes, discovered, build / "test-results/test", assigned,
                                           shards.SCRIPTS_DIR / "ci_test_weights.txt",
                                           build / "ci-shard/run-record.tsv").problems
    for problem in problems:
        print(problem)
    print("문제 %d건" % len(problems))


if __name__ == "__main__":
    main()
