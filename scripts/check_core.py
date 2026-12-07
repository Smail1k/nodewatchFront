"""Автономная проверка логики без Gradle, Compose и JUnit runner."""
import os
from pathlib import Path
import shutil
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]
compiler = os.environ.get("KOTLINC") or shutil.which("kotlinc")
if not compiler:
    bundled = Path("/Applications/IntelliJ IDEA.app/Contents/plugins/Kotlin/kotlinc/bin/kotlinc")
    compiler = str(bundled) if bundled.exists() else None
if not compiler:
    raise SystemExit("Укажите KOTLINC — путь к локальному kotlinc")
lib = Path(compiler).resolve().parent.parent / "lib"
classpath = os.pathsep.join(str(lib / name) for name in ("kotlin-test.jar", "kotlin-stdlib.jar"))
jackson = []
cache = Path.home() / ".gradle/caches/modules-2/files-2.1/com.fasterxml.jackson.core"
for artifact in ("jackson-databind", "jackson-core", "jackson-annotations"):
    matches = [p for p in (cache / artifact).rglob("*.jar") if not p.name.endswith(("-sources.jar", "-javadoc.jar"))]
    if not matches:
        raise SystemExit("Нет локального Jackson: " + artifact)
    jackson.append(str(sorted(matches)[-1]))
classpath += os.pathsep + os.pathsep.join(jackson)
with tempfile.TemporaryDirectory(prefix="nodewatch-check-") as tmp:
    directory = Path(tmp)
    tests = []
    for source in (ROOT / "src/test/kotlin/ru/nodewatch").glob("*Test.kt"):
        text = source.read_text()
        # Убираем только зависимость на аннотации: тела проверок остаются исходными.
        target = directory / source.name
        target.write_text(text.replace("import org.junit.jupiter.api.Test", "").replace("@Test ", ""))
        tests.append(target)
    runner = directory / "Checks.kt"
    runner.write_text('''import ru.nodewatch.*
fun main() {
    var count = 0
    listOf(MonitoringTest(), CsvExportTest(), ApiTest()).forEach { test ->
        test.javaClass.declaredMethods.filter { java.lang.reflect.Modifier.isPublic(it.modifiers) && it.parameterCount == 0 && !it.isSynthetic }
            .sortedBy { it.name }.forEach { method ->
                method.invoke(test)
                println("PASS: ${method.name}")
                count++
            }
    }
    println("PASS: $count logic checks")
}
''')
    sources = list((ROOT / "src/main/kotlin/ru/nodewatch/model").glob("*.kt"))
    sources += [ROOT / "src/main/kotlin/ru/nodewatch/data" / name for name in ("DemoRepository.kt", "CsvExport.kt")]
    sources += list((ROOT / "src/main/kotlin/ru/nodewatch/network").glob("*.kt"))
    classes = directory / "classes"
    subprocess.run([compiler, "-jvm-target", "21", "-classpath", classpath, "-d", str(classes), *map(str, sources + tests + [runner])], check=True)
    resources = ROOT / "src/test/resources"
    if resources.exists():
        shutil.copytree(resources, classes, dirs_exist_ok=True)
    subprocess.run(["java", "-cp", str(classes) + os.pathsep + classpath, "ChecksKt"], check=True)
