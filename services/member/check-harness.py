"""Harness 0.6.0 の実行範囲と異常時の検出を検証する。"""
import json
from pathlib import Path
import shutil
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parent
REPORT = Path("target/spring-api-harness/results.sarif")


def results(project):
    runs = json.loads((project / REPORT).read_text())["runs"]
    rules = {}
    for run in runs:
        rule = run["tool"]["driver"]["rules"][0]["id"]
        if rule in rules:
            raise ValueError(f"規約が重複しています: {rule}")
        rules[rule] = run["properties"]
    return rules


def check(rules):
    # 未選択のセットは集計外。選択した規約は対象 SQL のない場合だけ区別する。
    selected = {key: value for key, value in rules.items()
                if key.startswith(("java.", "spring.", "testing."))}
    if len(selected) != 33:
        raise ValueError("選択規約の数が Harness 0.6.0 の想定と異なります")
    for rule, result in selected.items():
        if result["status"] == "PASS":
            continue
        if (rule == "testing.data-jdbc-sql" and result["status"] == "SKIPPED"
                and result["reason"] == "SQL参照を検査するDataJdbcTestの@Sqlがありません"):
            print(f"対象なし: {rule} ({result['reason']})")
            continue
        raise ValueError(f"{rule}: {result['status']}")


def expect_failure(project, *goals):
    (project / REPORT).unlink(missing_ok=True)
    process = subprocess.run([ROOT / "mvnw", "-B", "-ntp", "-f", project / "pom.xml",
                              *goals, "spring-api-harness:check"], stdout=subprocess.PIPE)
    if process.returncode == 0:
        raise RuntimeError("異常系で Maven が成功しました")
    return results(project)


baseline = results(ROOT)
check(baseline)
print("選択した規約の予期しないスキップを拒否する")
try:
    check({**baseline, "spring.jdbc-update-count": {"status": "SKIPPED"}})
except ValueError:
    pass
else:
    raise RuntimeError("想定外の SKIPPED を見逃しました")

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
    failed = expect_failure(project, "test-compile")
    for key in ("spring.jdbc-update-count", "java.no-var", "testing.no-discarded-assert-that"):
        if failed[key]["status"] != "FAIL":
            raise RuntimeError(f"違反未検出: {key}")

    print("構文エラーを検出する")
    (project / "src/main/java/BadUpdate.java").write_text("class BadUpdate {")
    broken = expect_failure(project)
    if broken["java.no-var"]["status"] != "ERROR":
        raise RuntimeError("解析エラー未検出")
