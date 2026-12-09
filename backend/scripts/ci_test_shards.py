#!/usr/bin/env python3
"""CI backend 테스트 묶음 도구 (ADR ci_lint/02). 표준 라이브러리만 쓰고 Python 3.9에서 돈다."""
import argparse
import os
import subprocess
import sys
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[2]


def judge_gate(changes, backend, shards):
    """backend-test 집계 판정. (성공 여부, 한 줄 사유)를 돌려준다."""
    if changes == "success" and backend == "true" and shards == "success":
        return True, "전체를 돌았고 모든 묶음이 통과했다"
    if changes == "success" and backend == "false" and shards == "skipped":
        return True, "frontend/만 바꾼 PR이라 묶음을 건너뛰었다"
    return False, "backend-test 실패: changes=%s, backend='%s', backend-test-shard=%s" % (changes, backend, shards)


def run_git(repo_dir, *args):
    done = subprocess.run(["git", *args], cwd=str(repo_dir), check=True,
                          stdout=subprocess.PIPE, stderr=subprocess.PIPE, encoding="utf-8", errors="replace")
    return done.stdout


def judge_changes(event, parents, head_sha, paths):
    """바뀐 경로로 backend 테스트 필요 여부를 판정한다. (backend 여부, 이유)를 돌려준다."""
    if event != "pull_request":
        return True, "pull_request가 아닌 이벤트(%s)라 전체를 돈다" % (event or "빈 값")
    if len(parents) != 2:
        return True, "HEAD의 부모가 %d개라 PR 병합 커밋으로 볼 수 없어 전체를 돈다" % len(parents)
    if parents[1] != head_sha:
        return True, "두 번째 부모(%s)가 PR head(%s)와 달라 전체를 돈다" % (parents[1], head_sha or "빈 값")
    if not paths:
        return True, "바뀐 파일이 없어 전체를 돈다"
    outside = [path for path in paths if not path.startswith("frontend/")]
    if not outside:
        return False, "바뀐 파일 %d개가 모두 frontend/ 아래다" % len(paths)
    return True, "frontend/ 밖의 파일이 있어 전체를 돈다: %s" % outside[0]


def detect_changes(event, head_sha, repo_dir):
    """git 저장소에서 부모와 바뀐 경로를 읽어 judge_changes로 판정한다. 예외는 전체 실행(True)으로 돌린다."""
    try:
        parents = run_git(repo_dir, "rev-list", "--parents", "-n", "1", "HEAD").split()[1:]
        paths = [path for path in run_git(repo_dir, "diff", "--no-renames", "--name-only", "-z", "HEAD^1", "HEAD").split("\0") if path]
        return judge_changes(event, parents, head_sha, paths)
    except Exception as error:
        return True, "판정 중 오류가 나 전체를 돈다: %s" % error


INTEGRATION_WEIGHT = 22
OTHER_WEIGHT = 5


def read_weights(path):
    """가중치 파일을 읽어 {클래스 전체 이름: 0.1초 단위 정수 무게}를 돌려준다. 모양이 틀리면 ValueError."""
    weights = {}
    with open(path, encoding="utf-8") as lines:
        for number, raw in enumerate(lines, start=1):
            line = raw.strip()
            if not line or line.startswith("#"):
                continue
            fields = line.split()
            if len(fields) != 2 or not fields[1].isdigit():
                raise ValueError("가중치 파일 %d번째 줄의 모양이 틀렸다(<클래스 전체 이름> <초(정수)>): %s" % (number, line))
            if fields[0] in weights:
                raise ValueError("가중치 파일 %d번째 줄에 같은 클래스가 또 있다: %s" % (number, fields[0]))
            weights[fields[0]] = int(fields[1]) * 10
    return weights


def class_weight(name, weights):
    """가중치 표가 이기고, 없으면 이름 기본값(IntegrationTest로 끝나면 2.2초, 아니면 0.5초)이다."""
    if name in weights:
        return weights[name]
    return INTEGRATION_WEIGHT if name.rsplit(".", 1)[-1].endswith("IntegrationTest") else OTHER_WEIGHT


def outer_class(name):
    return name.split("$", 1)[0]


def assign_shards(class_names, weights, count):
    """바깥 클래스를 무게 순으로 가장 가벼운 묶음에 넣는다. 묶음마다 정렬한 바깥 클래스 이름 목록을 돌려준다."""
    outers = sorted(set(outer_class(name) for name in class_names))
    ordered = sorted(outers, key=lambda name: (-class_weight(name, weights), name))
    loads = [0] * count
    assigned = [[] for _ in range(count)]
    for name in ordered:
        lightest = loads.index(min(loads))
        loads[lightest] += class_weight(name, weights)
        assigned[lightest].append(name)
    return [sorted(shard) for shard in assigned]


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


def run_changes(args):
    backend, reason = detect_changes(args.event, args.head_sha, args.repo_dir)
    line = "backend=%s" % ("true" if backend else "false")
    print(line)
    print(reason)
    append_step_summary("### backend 테스트 필요 여부\n\n- %s\n- 이유: %s" % (line, reason))
    output_path = os.environ.get("GITHUB_OUTPUT")
    if output_path:
        try:
            with open(output_path, "a", encoding="utf-8") as output:
                output.write(line + "\n")
        except OSError as error:
            print("GITHUB_OUTPUT에 쓰지 못했다: %s" % error)
            return 1
    return 0


def build_parser():
    parser = argparse.ArgumentParser(description="CI backend 테스트 묶음 도구")
    commands = parser.add_subparsers(dest="command", required=True)
    gate = commands.add_parser("gate", help="backend-test 집계 판정")
    gate.add_argument("--changes", required=True)
    gate.add_argument("--backend", required=True)
    gate.add_argument("--shards", required=True)
    gate.set_defaults(handler=run_gate)

    changes = commands.add_parser("changes", help="frontend/만 바꾼 PR인지 판정")
    changes.add_argument("--event", required=True)
    changes.add_argument("--head-sha", required=True)
    changes.add_argument("--repo-dir", default=str(REPO_ROOT))
    changes.set_defaults(handler=run_changes)
    return parser


def main(argv=None):
    args = build_parser().parse_args(argv)
    return args.handler(args)


if __name__ == "__main__":
    sys.exit(main())
