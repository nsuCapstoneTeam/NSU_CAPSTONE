#!/usr/bin/env python3
"""CI backend 테스트 묶음 도구 (ADR ci_lint/02, 03). 표준 라이브러리만 쓰고 Python 3.9에서 돈다."""
import argparse
from collections import namedtuple
import os
import re
import subprocess
import sys
from pathlib import Path
import xml.etree.ElementTree as ET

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


WEIGHT_TABLE_MIN_SECONDS = 10.0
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


SLOW_RATIO = 1.3
KNOWN_LIMITS = "판정이 틀릴 수 있는 경우(알려진 한계)는 docs/adr/ci_lint/03_test_discovery_check.md 4절을 본다."
FAST_RATIO = 0.7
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


def describe_names(names, limit=20):
    """앞 limit개와 전체 건수를 한 문장으로 보여 준다."""
    return "전체 %d건, 앞 %d개: %s" % (len(names), min(limit, len(names)), ", ".join(names[:limit]))


class PlanError(Exception):
    """묶음을 정할 수 없을 때 읽는 사람이 바로 알아볼 문장을 담는다."""


Plan = namedtuple("Plan", "patterns assigned warnings sizes total")


def plan_includes(classes_dir, discovered_dir, weights_path, shard, count):
    """이 묶음의 include 패턴과 배정 클래스를 정한다. 발견 검사(D1, D3~D6)나 불변식이 깨지면 PlanError."""
    if not 1 <= shard <= count:
        raise PlanError("묶음 번호는 1~%d 사이여야 한다: %d" % (count, shard))
    outer, class_files = list_classes(classes_dir)
    if not outer:
        raise PlanError("테스트 클래스 폴더가 없거나 비었다. 먼저 ./gradlew testClasses를 돌려야 한다: %s" % classes_dir)
    discovery_problems = check_discovery(discovered_dir, outer).problems
    if discovery_problems:
        raise PlanError("발견 검사에 실패했다. %s" % " / ".join(discovery_problems))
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


Results = namedtuple("Results", "executed tests failures skipped seconds failed")


def read_results(results_dir):
    """Gradle 결과 XML을 읽는다. 실행한 클래스는 testcase의 classname에서만 읽는다.

    testcase가 없는 파일은 실행 증거로 쓰지 않고 건수·시간에만 더한다. testsuite의 name(@DisplayName)은 쓰지 않는다.
    """
    executed, failed = set(), []
    tests = failures = skipped = 0
    seconds = 0.0
    folder = Path(results_dir)
    for path in sorted(folder.glob("TEST-*.xml")) if folder.is_dir() else []:
        suite = ET.parse(str(path)).getroot()
        tests += int(suite.get("tests", 0))
        failures += int(suite.get("failures", 0)) + int(suite.get("errors", 0))
        skipped += int(suite.get("skipped", 0))
        seconds += float(suite.get("time", 0))
        cases = suite.findall("testcase")
        executed.update(case.get("classname") for case in cases if case.get("classname"))
        for case in cases:
            if case.find("failure") is not None or case.find("error") is not None:
                failed.append("%s > %s" % (case.get("classname") or path.name[len("TEST-"):-len(".xml")], case.get("name")))
    return Results(executed, tests, failures, skipped, seconds, sorted(failed))


def lost_name(name):
    """D3: 클래스 이름이 비었거나 공백이 들었다."""
    return not name or any(character.isspace() for character in name)


DISCOVER_FIRST = "backend에서 ./gradlew testClasses ciDiscoverTests -I scripts/ci_test_discovery.init.gradle을 먼저 돌려야 한다"
Discovery = namedtuple("Discovery", "problem names unnamed unskipped")


def read_discovered(discovered_dir):
    """발견 결과 XML을 읽는다. 클래스 이름은 testcase의 classname에서만 읽는다.

    classname이 비었거나 공백이 든 줄(D3)은 unnamed에만 넣는다. unskipped는 '건너뜀'(skipped 자식)이 아닌 줄의 이름이다.
    """
    folder = Path(discovered_dir)
    if not folder.is_dir():
        return Discovery("발견 폴더가 없다: %s. %s" % (folder, DISCOVER_FIRST), set(), [], set())
    paths = sorted(folder.glob("TEST-*.xml"))
    if not paths:
        return Discovery("발견 폴더에 TEST-*.xml이 없다: %s. %s" % (folder, DISCOVER_FIRST), set(), [], set())
    names, unnamed, unskipped = set(), [], set()
    cases = []
    for path in paths:
        try:
            cases += ET.parse(str(path)).getroot().findall("testcase")
        except ET.ParseError as error:
            return Discovery("발견 결과 XML을 읽지 못했다: %s (%s)" % (path, error), set(), [], set())
    if not cases:
        return Discovery("발견 결과의 testcase가 0개다: %s" % folder, set(), [], set())
    for case in cases:
        name = case.get("classname") or ""
        if lost_name(name):
            unnamed.append(name)
            continue
        names.add(name)
        if case.find("skipped") is None:
            unskipped.add(name)
    return Discovery(None, names, sorted(unnamed), unskipped)


RECORD_KINDS, RECORD_SHAPES, RECORD_RESULTS = ("test", "suite"), ("leaf", "composite"), ("SUCCESS", "FAILURE", "SKIPPED")


class RecordError(Exception):
    """기록 파일이 없거나 모양이 틀렸다."""


class RecordRow(namedtuple("RecordRow", "kind shape result chain")):
    """기록 한 줄. chain은 이 이벤트의 클래스 이름(넷째 칸)부터 조상들의 클래스 이름(가까운 것부터)이다."""

    @property
    def name(self):
        return self.chain[0]

    @property
    def root(self):
        return self.chain[-1]


def read_record(path):
    """발견·실행 기록(탭으로 나눈 줄)을 읽는다. 빈 줄은 건너뛴다."""
    if not Path(path).is_file():
        raise RecordError("기록 파일이 없다: %s" % path)
    rows, bad = [], []
    for line in Path(path).read_text(encoding="utf-8").splitlines():
        if not line:
            continue
        fields = line.split("\t")
        if (len(fields) < 4 or fields[0] not in RECORD_KINDS or fields[1] not in RECORD_SHAPES
                or fields[2] not in RECORD_RESULTS or not all(fields[3:])):
            bad.append(line)
            continue
        rows.append(RecordRow(fields[0], fields[1], fields[2], tuple(fields[3:])))
    if bad:
        raise RecordError("기록 파일에 모양이 틀린 줄이 있다: %s. %s" % (path, describe_names(bad)))
    return rows


def record_closure(rows):
    """기록 닫힘을 어긴 것을 설명하는 문장 목록(ADR ci_lint/03 3절)."""
    problems = ["조상이 없는 개별 테스트 줄: %s" % row.name
                for row in rows if row.kind == "test" and row.shape == "leaf" and len(row.chain) < 2]
    suite_chains = {}
    for row in rows:
        if row.kind == "suite":
            chain = [name for index, name in enumerate(row.chain) if index == 0 or row.chain[index - 1] != name]
            suite_chains.setdefault(row.name, []).append(chain)
    for root in set(row.root for row in rows):
        chains = suite_chains.get(root)
        if not chains or any(chain != [root] for chain in chains):
            problems.append("뿌리가 최상위 suite가 아니다: %s" % root)
    return sorted(set(problems))


DiscoveryCheck = namedtuple("DiscoveryCheck", "problems names roots")


def record_roots(rows):
    """{이름: 그 이름을 낸 뿌리 집합}."""
    roots = {}
    for row in rows:
        roots.setdefault(row.name, set()).add(row.root)
    return roots


def check_discovery(discovered_dir, outer, results_dir=None):
    """발견 검사 D1~D6(ADR ci_lint/03 3절). results_dir를 주면 D2도 한다.

    D는 names, 발견 기록의 이름별 뿌리 집합은 roots로 돌려준다.
    """
    discovery = read_discovered(discovered_dir)
    problems = []
    if results_dir is not None and Path(results_dir).resolve() == Path(discovered_dir).resolve():
        problems.append("D2 발견 폴더와 결과 폴더가 같다: %s. dry-run 결과를 실제 결과로 읽으면 (b)가 공허하게 통과한다"
                        % Path(results_dir).resolve())
    if discovery.problem:
        return DiscoveryCheck(problems + ["D1 " + discovery.problem], set(), {})
    if discovery.unnamed:
        problems.append("D3 발견 결과에 클래스 이름을 잃은 줄이 있다(클래스 템플릿 등). classname %s. %s"
                        % (describe_names(discovery.unnamed), KNOWN_LIMITS))
    if discovery.unskipped:
        problems.append("D4 발견 결과에 '건너뜀'이 아닌 줄이 있다. 발견 작업이 dry-run으로 돌지 않았다. %s"
                        % describe_names(sorted(discovery.unskipped)))
    unknown = sorted(name for name in discovery.names if outer_class(name) not in outer)
    if unknown:
        problems.append("D5 바깥 클래스가 클래스 폴더에 없는 발견 이름이 있다. 어느 묶음에도 배정되지 않는다. %s"
                        % describe_names(unknown))
    try:
        rows = read_record(Path(discovered_dir) / "record.tsv")
    except RecordError as error:
        return DiscoveryCheck(problems + ["D6 발견 기록을 믿을 수 없다. %s. %s" % (error, KNOWN_LIMITS)], discovery.names, {})
    roots = record_roots(rows)
    broken = record_closure(rows)
    if broken:
        problems.append("D6 발견 기록이 기록 닫힘을 어긴다. 기록 코드가 조상을 끝까지 걷지 않았다. %s. %s"
                        % (describe_names(broken), KNOWN_LIMITS))
    foreign = sorted(set("%s → %s" % (row.root, row.name) for row in rows
                         if not lost_name(row.name) and row.name != row.root and not row.name.startswith(row.root + "$")))
    if foreign:
        problems.append("D6 바깥 클래스가 다른 뿌리가 낸 이름이 있다(다른 최상위 클래스가 상속한 @Nested 등). "
                        "@Nested 클래스를 실제로 도는 구체 클래스 안에 선언해야 한다. 뿌리 → 이름 %s. %s"
                        % (describe_names(foreign), KNOWN_LIMITS))
    unrecorded = sorted(discovery.names - set(roots))
    if unrecorded:
        problems.append("D6 발견 기록에 없는 발견 이름이 있다. 기록 코드가 깨졌다. %s. %s" % (describe_names(unrecorded), KNOWN_LIMITS))
    return DiscoveryCheck(problems, discovery.names, roots)


VerifyReport = namedtuple("VerifyReport", "problems warnings summary")


def verify_shard(shard, count, classes_dir, discovered_dir, results_dir, assigned_path, weights_path, run_record_path):
    """한 묶음의 실행 결과가 배정·발견과 맞는지 (a)~(c), (e), (f)와 D1~D6으로 확인한다(ADR ci_lint/03 3절)."""
    assigned = set(line.strip() for line in Path(assigned_path).read_text(encoding="utf-8").splitlines() if line.strip())
    results = read_results(results_dir)
    executed_outer = set(outer_class(name) for name in results.executed)
    outer, _ = list_classes(classes_dir)
    discovery = check_discovery(discovered_dir, outer, results_dir)
    problems = list(discovery.problems)
    unassigned = sorted(executed_outer - assigned)
    if unassigned:
        problems.append("(a) 배정하지 않은 클래스가 실행됐다. %s" % describe_names(unassigned))
    expected = set(name for name in discovery.names if outer_class(name) in assigned)
    not_run = sorted(expected - results.executed)
    if not_run:
        problems.append("(b) 배정한 테스트 클래스가 실행되지 않았다. %s. %s" % (describe_names(not_run), KNOWN_LIMITS))
    try:
        run_rows, run_error = read_record(run_record_path), None
    except RecordError as error:
        run_rows, run_error = [], error
    ran_tests = [row for row in run_rows if row.kind == "test" and row.shape == "leaf" and row.result in ("SUCCESS", "FAILURE")]
    if run_error is not None:
        problems.append("(f) 실행 기록을 믿을 수 없다. %s. %s" % (run_error, KNOWN_LIMITS))
    broken = record_closure(run_rows)
    if broken:
        problems.append("(f) 실행 기록이 기록 닫힘을 어긴다. %s. %s" % (describe_names(broken), KNOWN_LIMITS))
    run_roots = record_roots(run_rows)
    unrecorded = sorted(results.executed - set(run_roots))
    if unrecorded and run_error is None:
        problems.append("(f) 결과 XML에 있으나 실행 기록에 없는 이름이 있다. 이 묶음 test가 실행하지 않은 결과가 섞였다. %s. %s"
                        % (describe_names(unrecorded), KNOWN_LIMITS))
    differ = ["%s: 실행 {%s}, 발견 {%s}" % (name, ", ".join(sorted(run_roots[name])),
                                          ", ".join(sorted(discovery.roots.get(name, ()))))
              for name in sorted(results.executed & set(run_roots)) if run_roots[name] != discovery.roots.get(name, set())]
    if differ:
        problems.append("(f) 이름을 낸 뿌리 클래스 집합이 실행과 발견에서 다르다. 한 뿌리가 돌지 않았거나 "
                        "다른 클래스가 이름을 채웠다. %s. %s" % (describe_names(differ), KNOWN_LIMITS))
    if not results.executed:
        problems.append("(c) 실행한 클래스가 0개다")
    elif not ran_tests:
        problems.append("(c) 실행 기록에 성공하거나 실패한 개별 테스트가 0건이다: %s. 묶음 test가 dry-run으로 돌았는지, "
                        "이 묶음의 테스트가 모두 건너뛰어졌는지(@Disabled, 가정 실패, 조건부 실행), 호출이 0건인지"
                        "(빈 스트림을 돌려주는 @TestFactory, allowZeroInvocations = true인 파라미터 테스트) 확인한다. "
                        "실행 기록이 없으면 (f)가 함께 알린다. %s" % (run_record_path, KNOWN_LIMITS))
    undiscovered = sorted(results.executed - discovery.names)
    if undiscovered:
        problems.append("(e) 발견하지 않은 이름이 실행됐다. 발견이 실제 실행보다 작다. %s. %s"
                        % (describe_names(undiscovered), KNOWN_LIMITS))
    weights = read_weights(weights_path)
    sizes = [len(names) for names in assign_shards(sorted(outer), weights, count)]
    predicted = sum(class_weight(name, weights) for name in assigned) / 10.0
    ratio = results.seconds / predicted if predicted else None
    warnings = []
    if ratio is not None and (ratio > SLOW_RATIO or ratio < FAST_RATIO):
        warnings.append("::warning::묶음 %d의 실측÷예측이 %.2f다(%.1f 초과 또는 %.1f 미만). 가중치가 낡았을 수 있다"
                        % (shard, ratio, SLOW_RATIO, FAST_RATIO))
    rows = [
        ("전체 클래스(U)", len(outer)),
        ("묶음 크기의 합", sum(sizes)),
        ("배정(A)", len(assigned)),
        ("발견(D)", len(discovery.names)),
        ("돌았어야 할 이름(E)", "%d (중첩 %d)" % (len(expected), sum("$" in name for name in expected))),
        ("실행(X)", "%d (중첩 %d)" % (len(results.executed), sum("$" in name for name in results.executed))),
        ("성공·실패한 개별 테스트 줄(실행 기록)", len(ran_tests)),
        ("테스트 건수", "통과 %d, 실패 %d, 건너뜀 %d"
         % (results.tests - results.failures - results.skipped, results.failures, results.skipped)),
        ("예측 초", "%.1f" % predicted),
        ("실측 초", "%.1f" % results.seconds),
        ("실측÷예측", "%.2f" % ratio if ratio is not None else "-"),
    ]
    lines = ["### 묶음 %d/%d 검증" % (shard, count), "", "| 항목 | 값 |", "|---|---|"]
    lines += ["| %s | %s |" % row for row in rows]
    if results.failed:
        lines += ["", "실패한 테스트:"] + ["- %s" % name for name in results.failed]
    return VerifyReport(problems, warnings, "\n".join(lines))


def class_seconds(results_dir):
    """결과 XML 폴더에서 바깥 클래스별 시간 합(중첩 클래스 시간 포함)을 구한다."""
    totals = {}
    folder = Path(results_dir)
    for path in sorted(folder.glob("TEST-*.xml")) if folder.is_dir() else []:
        name = outer_class(path.name[len("TEST-"):-len(".xml")])
        totals[name] = totals.get(name, 0.0) + float(ET.parse(str(path)).getroot().get("time", 0))
    return totals


def render_weights(seconds):
    """가중치 파일 내용을 만든다. 반올림 전 10초 이상인 클래스만, 반올림 전 초의 큰 순서로 쓴다."""
    listed = sorted((name for name, value in seconds.items() if value >= WEIGHT_TABLE_MIN_SECONDS),
                    key=lambda name: (-seconds[name], name))
    lines = [
        "# CI 테스트 묶음 가중치: <클래스 전체 이름> <초(반올림한 정수)>. 반올림 전 10초 이상 걸린 바깥 클래스만 둔다.",
        "# 출처: (결과를 낸 실행 번호와 커밋을 여기에 적는다). 중첩 클래스 시간은 바깥 클래스에 더했다.",
        "# 다시 만들기: python3 backend/scripts/ci_test_shards.py weights --results <결과 XML 폴더>",
        "# 표에 없는 클래스는 이름 기본값(IntegrationTest로 끝나면 2.2초, 그 밖 0.5초)을 쓴다.",
    ]
    lines += ["%s %d" % (name, int(seconds[name] + 0.5)) for name in listed]
    unlisted = [name for name in seconds if seconds[name] < WEIGHT_TABLE_MIN_SECONDS]
    for label, group, default in (("통합 테스트", [n for n in unlisted if n.rsplit(".", 1)[-1].endswith("IntegrationTest")], INTEGRATION_WEIGHT),
                                  ("그 밖", [n for n in unlisted if not n.rsplit(".", 1)[-1].endswith("IntegrationTest")], OTHER_WEIGHT)):
        average = "%.2f초" % (sum(seconds[n] for n in group) / len(group)) if group else "-"
        lines.append("# 표에 넣지 않은 %s %d개 평균 %s(이름 기본값 %.1f초)" % (label, len(group), average, default / 10.0))
    return "\n".join(lines) + "\n"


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


def run_verify(args):
    try:
        report = verify_shard(args.shard, args.count, args.classes_dir, args.discovered_dir, args.results_dir,
                              args.assigned, args.weights, args.run_record)
    except (ValueError, OSError, ET.ParseError) as error:
        print("::error::묶음 검증을 하지 못했다: %s" % error)
        return 1
    print(report.summary)
    append_step_summary(report.summary)
    for warning in report.warnings:
        print(warning)
    for problem in report.problems:
        print("::error::%s" % problem)
    return 1 if report.problems else 0


def run_weights(args):
    seconds = class_seconds(args.results)
    if not seconds:
        print("::error::결과 XML(TEST-*.xml)이 없다: %s" % args.results)
        return 1
    print(render_weights(seconds), end="")
    return 0


def run_includes(args):
    try:
        plan = plan_includes(args.classes_dir, args.discovered_dir, args.weights, args.shard, args.count)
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
    includes.add_argument("--discovered-dir", default=str(BACKEND_DIR / "build/ci-shard/discovered"))
    includes.add_argument("--weights", default=str(SCRIPTS_DIR / "ci_test_weights.txt"))
    includes.add_argument("--out-dir", default=str(BACKEND_DIR / "build/ci-shard"))
    includes.set_defaults(handler=run_includes)

    verify = commands.add_parser("verify", help="묶음 실행 결과 검증과 요약")
    verify.add_argument("--shard", type=int, required=True)
    verify.add_argument("--of", type=int, required=True, dest="count")
    verify.add_argument("--classes-dir", default=str(BACKEND_DIR / "build/classes/java/test"))
    verify.add_argument("--discovered-dir", default=str(BACKEND_DIR / "build/ci-shard/discovered"))
    verify.add_argument("--results-dir", default=str(BACKEND_DIR / "build/test-results/test"))
    verify.add_argument("--assigned", default=str(BACKEND_DIR / "build/ci-shard/assigned.txt"))
    verify.add_argument("--weights", default=str(SCRIPTS_DIR / "ci_test_weights.txt"))
    verify.add_argument("--run-record", default=str(BACKEND_DIR / "build/ci-shard/run-record.tsv"))
    verify.set_defaults(handler=run_verify)

    weights = commands.add_parser("weights", help="결과 XML로 가중치 파일 내용 만들기")
    weights.add_argument("--results", required=True)
    weights.set_defaults(handler=run_weights)
    return parser


def main(argv=None):
    args = build_parser().parse_args(argv)
    return args.handler(args)


if __name__ == "__main__":
    sys.exit(main())
