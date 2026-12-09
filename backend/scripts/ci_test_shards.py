#!/usr/bin/env python3
"""CI backend 테스트 묶음 도구 (ADR ci_lint/02). 표준 라이브러리만 쓰고 Python 3.9에서 돈다."""
import argparse
from collections import namedtuple
import os
import re
import subprocess
import sys
from pathlib import Path

SCRIPTS_DIR = Path(__file__).resolve().parent
REPO_ROOT = SCRIPTS_DIR.parents[1]
BACKEND_DIR = REPO_ROOT / "backend"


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


TEST_ANNOTATION = re.compile(r"^[ \t]*@(?:Test|ParameterizedTest|RepeatedTest|TestFactory|TestTemplate)\b", re.MULTILINE)
TOP_LEVEL_ABSTRACT = re.compile(r"^(?:public\s+)?abstract\s+(?:sealed\s+)?class\b", re.MULTILINE)
IGNORED_CLASS_NAMES = ("module-info", "package-info")


def list_classes(classes_dir):
    """클래스 폴더의 (바깥 클래스 이름 집합 U, 중첩 포함 모든 클래스 이름의 정렬 목록)을 돌려준다."""
    root = Path(classes_dir)
    names = []
    if root.is_dir():
        for path in root.rglob("*.class"):
            name = path.relative_to(root).with_suffix("").as_posix().replace("/", ".")
            if name.rsplit(".", 1)[-1] not in IGNORED_CLASS_NAMES:
                names.append(name)
    return set(outer_class(name) for name in names), sorted(names)


def gradle_patterns(outer_names):
    """바깥 클래스마다 Gradle Test.include 패턴 둘(Foo.class, Foo$*.class)을 만든다."""
    patterns = []
    for name in outer_names:
        path = name.replace(".", "/")
        patterns.append(path + ".class")
        patterns.append(path + "$*.class")
    return patterns


def check_partition(class_files, shard_patterns):
    """모든 .class 파일이 정확히 한 묶음의 패턴에만 걸리는지 확인하고, 어긴 것을 설명하는 문장 목록을 돌려준다.

    패턴은 Ant식으로 읽는다. `*`는 `/`를 뺀 모든 문자이고 나머지는 글자 그대로다.
    """
    compiled = [[re.compile("[^/]*".join(re.escape(part) for part in pattern.split("*")) + "$")
                 for pattern in patterns] for patterns in shard_patterns]
    problems = []
    for name in class_files:
        path = name.replace(".", "/") + ".class"
        matched = [number for number, patterns in enumerate(compiled, start=1)
                   if any(regex.match(path) for regex in patterns)]
        if len(matched) != 1:
            where = "어느 묶음에도 걸리지 않는다" if not matched else "묶음 %s에 모두 걸린다" % ", ".join(str(n) for n in matched)
            problems.append("%s: %s" % (name, where))
    return problems


def scan_test_sources(sources_dir):
    """테스트 소스에서 테스트 주석이 줄 머리에 있는 비추상 파일의 클래스 전체 이름 집합을 돌려준다."""
    root = Path(sources_dir)
    found = set()
    for path in root.rglob("*.java"):
        text = path.read_text(encoding="utf-8", errors="replace")
        if TEST_ANNOTATION.search(text) and not TOP_LEVEL_ABSTRACT.search(text):
            found.add(path.relative_to(root).with_suffix("").as_posix().replace("/", "."))
    return found


def describe_names(names, limit=20):
    """앞 limit개와 전체 건수를 한 문장으로 보여 준다."""
    return "전체 %d건, 앞 %d개: %s" % (len(names), min(limit, len(names)), ", ".join(names[:limit]))


class PlanError(Exception):
    """묶음을 정할 수 없을 때 읽는 사람이 바로 알아볼 문장을 담는다."""


Plan = namedtuple("Plan", "patterns assigned warnings sizes total")


def plan_includes(classes_dir, sources_dir, weights_path, shard, count):
    """이 묶음의 include 패턴과 배정 클래스를 정한다. 불변식이 깨지면 PlanError."""
    if not 1 <= shard <= count:
        raise PlanError("묶음 번호는 1~%d 사이여야 한다: %d" % (count, shard))
    outer, class_files = list_classes(classes_dir)
    if not outer:
        raise PlanError("테스트 클래스 폴더가 없거나 비었다. 먼저 ./gradlew testClasses를 돌려야 한다: %s" % classes_dir)
    missing = sorted(scan_test_sources(sources_dir) - outer)
    if missing:
        raise PlanError("소스에 테스트가 있는데 클래스 폴더에 없는 클래스가 있다. %s" % describe_names(missing))
    weights = read_weights(weights_path)
    split = assign_shards(sorted(outer), weights, count)
    sizes = [len(names) for names in split]
    if sum(sizes) != len(outer):
        raise PlanError("묶음 크기의 합(%d)이 전체 클래스 수(%d)와 다르다" % (sum(sizes), len(outer)))
    problems = check_partition(class_files, [gradle_patterns(names) for names in split])
    if problems:
        raise PlanError("모든 .class 파일이 정확히 한 묶음에만 걸려야 한다. %s" % describe_names(problems))
    assigned = split[shard - 1]
    if not assigned:
        raise PlanError("묶음 %d가 비었다(전체 클래스 %d개, 묶음 %d개)" % (shard, len(outer), count))
    warnings = ["::warning::가중치 표에 있으나 클래스가 없다: %s" % name for name in sorted(set(weights) - outer)]
    return Plan(gradle_patterns(assigned), assigned, warnings, sizes, len(outer))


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


def run_includes(args):
    try:
        plan = plan_includes(args.classes_dir, args.sources_dir, args.weights, args.shard, args.count)
        out_dir = Path(args.out_dir)
        out_dir.mkdir(parents=True, exist_ok=True)
        (out_dir / "includes.txt").write_text("".join(pattern + "\n" for pattern in plan.patterns), encoding="utf-8")
        (out_dir / "assigned.txt").write_text("".join(name + "\n" for name in plan.assigned), encoding="utf-8")
    except (PlanError, ValueError, OSError) as error:
        print("::error::묶음을 정하지 못했다: %s" % error)
        return 1
    for warning in plan.warnings:
        print(warning)
    print("묶음 %d/%d: 전체 클래스 %d개, 이 묶음 %d개(묶음 크기 %s)"
          % (args.shard, args.count, plan.total, len(plan.assigned), ", ".join(str(size) for size in plan.sizes)))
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

    includes = commands.add_parser("includes", help="이 묶음의 Gradle include 패턴 만들기")
    includes.add_argument("--shard", type=int, required=True)
    includes.add_argument("--of", type=int, required=True, dest="count")
    includes.add_argument("--classes-dir", default=str(BACKEND_DIR / "build/classes/java/test"))
    includes.add_argument("--sources-dir", default=str(BACKEND_DIR / "src/test/java"))
    includes.add_argument("--weights", default=str(SCRIPTS_DIR / "ci_test_weights.txt"))
    includes.add_argument("--out-dir", default=str(BACKEND_DIR / "build/ci-shard"))
    includes.set_defaults(handler=run_includes)
    return parser


def main(argv=None):
    args = build_parser().parse_args(argv)
    return args.handler(args)


if __name__ == "__main__":
    sys.exit(main())
