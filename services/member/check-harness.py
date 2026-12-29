"""Harness 0.6.0 の実行範囲と異常時の検出を検証する。"""
import json
from pathlib import Path
import shutil
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parent
REPORT = Path("target/spring-api-harness/results.sarif")

# https://github.com/netakiryosuke/spring-api-harness/blob/v0.6.0/docs/rules.md
EXPECTED = {
    "java.no-static-import",
    "java.no-var",
    "java.close-resource",
    "java.empty-not-null",
    "java.exception-cause",
    "java.harness-suppression",
    "java.mutable-shared-type",
    "java.optional-usage",
    "java.text-block",
    "java.unnecessary-qualified-type",
    "java.value-comparison",
    "spring.constructor-injection",
    "spring.controller-no-sql",
    "spring.http-method-name",
    "spring.jdbc-update-count",
    "spring.no-circular-references",
    "spring.no-service-locator",
    "spring.problem-detail",
    "spring.proxy-boundary",
    "spring.request-body-constraints",
    "spring.required-path-variable",
    "spring.rest-domain-contract",
    "spring.rest-input",
    "spring.rest-path",
    "spring.structured-properties",
    "spring.transaction-boundary",
    "spring.typed-qualifier",
    "testing.data-jdbc-sql",
    "testing.given-when-then",
    "testing.no-discarded-assert-that",
    "testing.no-inject-mocks",
    "testing.use-assertj",
    "testing.use-mockmvc-tester",
    "ddd.clock",
    "ddd.domain-model",
    "ddd.enum-persistence",
    "ddd.independent-contract",
    "ddd.infrastructure-access",
    "ddd.port-and-repository-placement",
    "ddd.repository-signature",
    "layered.application-contract",
    "layered.controller-repository",
    "layered.cycles",
    "layered.direction",
    "layered.domain-dependency",
    "layered.domain-technology",
    "layered.four-layers",
    "layered.module-internals",
}


def results(runs):
    rules = {}
    for run in runs:
        descriptor, = run["tool"]["driver"]["rules"]
        rule = descriptor["id"]
        if rule in rules:
            raise ValueError(f"規約が重複しています: {rule}")
        rules[rule] = run["properties"]
    return rules


# 適用条件は README 参照。理由の変化も検出する。
SKIPS = {
    "layered.module-internals": "他モジュールの非公開パッケージが未設定",
    "layered.four-layers": "layered.requireFourLayersが無効",
    "ddd.enum-persistence": "ddd.enumStorageが未設定",
    "testing.data-jdbc-sql": "SQL参照を検査するDataJdbcTestの@Sqlがありません",
}


def check(rules):
    actual = rules.keys()
    if actual != EXPECTED:
        raise ValueError(f"規約IDの欠落: {sorted(EXPECTED - actual)}、未知: {sorted(actual - EXPECTED)}")
    for rule, result in rules.items():
        if rule in SKIPS:
            if result["status"] == "SKIPPED" and result["reason"] == SKIPS[rule]:
                continue
        elif result["status"] == "PASS":
            continue
        raise ValueError(f"{rule}: {result['status']}")


def expect_failure(project, *goals):
    (project / REPORT).unlink(missing_ok=True)
    process = subprocess.run([ROOT / "mvnw", "-B", "-ntp", "-f", project / "pom.xml",
                              *goals, "spring-api-harness:check"], stdout=subprocess.PIPE)
    if process.returncode == 0:
        raise RuntimeError("異常系で Maven が成功しました")
    return results(json.loads((project / REPORT).read_text())["runs"])


def expect_rejection(description, runs):
    try:
        check(results(runs))
    except ValueError:
        print(f"{description}を拒否しました")
        return
    raise RuntimeError(f"{description}を見逃しました")


runs = json.loads((ROOT / REPORT).read_text())["runs"]
check(results(runs))
for rule, reason in SKIPS.items():
    print(f"SKIPPED: {rule} ({reason})")
original = next(r for r in runs if r["tool"]["driver"]["rules"][0]["id"] == "java.no-var")
remaining = [r for r in runs if r is not original]
unknown = {"tool": {"driver": {"rules": [{"id": "java.unknown"}]}}, "properties": {"status": "PASS"}}
expect_rejection("同数の規約ID置換", remaining + [unknown])
expect_rejection("規約IDの欠落", remaining)
expect_rejection("規約IDの重複", runs + [original])
expect_rejection("未知の規約ID", runs + [unknown])
for status in ("SKIPPED", "ERROR"):
    expect_rejection(f"想定外の {status}", remaining + [dict(original, properties={"status": status})])

with tempfile.TemporaryDirectory() as directory:
    project = Path(directory)
    shutil.copy(ROOT / "pom.xml", project)
    shutil.copytree(ROOT / "src", project / "src")
    print("更新件数の破棄・var・未完了のアサーションを検出する")
    (project / "src/main/java/BadUpdate.java").write_text("""
import org.springframework.jdbc.core.simple.JdbcClient;
class BadUpdate {
    void update(JdbcClient jdbc) {
        var value = 1;
        jdbc.sql("UPDATE example SET n = ?").param(value).update();
    }
}
""")
    (project / "src/test/java/BadAssertion.java").write_text("""
import org.assertj.core.api.Assertions;
class BadAssertion {
    void check() { Assertions.assertThat(1); }
}
""")
    print("実際の会員Repositoryへの get 追加と Domain から Infrastructure への依存を検出する")
    base = project / "src/main/java/com/netakiryosuke/member"
    repository = base / "domain/repository/MemberRepository.java"
    repository.write_text(repository.read_text().replace("Member save(Member member);", """
    Member save(Member member);
    default Member get(UUID id) { return findById(id).orElseThrow(); }
    """))
    (base / "infrastructure/BadAdapter.java").write_text("""
package com.netakiryosuke.member.infrastructure;
public class BadAdapter {}
""")
    (base / "domain/BadDependency.java").write_text("""
package com.netakiryosuke.member.domain;
import com.netakiryosuke.member.infrastructure.BadAdapter;
class BadDependency { BadAdapter adapter; }
""")
    failed = expect_failure(project, "test-compile")
    for key in ("ddd.repository-signature", "layered.domain-dependency",
                "spring.jdbc-update-count", "java.no-var", "testing.no-discarded-assert-that"):
        if failed[key]["status"] != "FAIL":
            raise RuntimeError(f"違反未検出: {key}")
        print(f"違反例: {key} = FAIL")

    print("構文エラーを検出する")
    (project / "src/main/java/BadUpdate.java").write_text("class BadUpdate {")
    broken = expect_failure(project)
    if broken["java.no-var"]["status"] != "ERROR":
        raise RuntimeError("解析エラー未検出")
