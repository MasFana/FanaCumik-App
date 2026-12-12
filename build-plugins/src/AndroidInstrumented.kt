package com.masfana.buildplugins

import org.jetbrains.amper.plugins.Input
import org.jetbrains.amper.plugins.TaskAction
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.util.concurrent.TimeUnit
import kotlin.io.path.exists
import kotlin.io.path.fileSize
import kotlin.io.path.name

private const val COMPONENT = "com.masfana.fanacumik.hdtiles.test/.HdTileInstrumentation"
private const val TIMEOUT_SECONDS = 180L

/**
 * Runs the instrumented test from `androidInstrumented` on a connected device.
 *
 * Skips (printing SKIPPED, exit 0) when adb or a device is missing: the check is part of
 * `./kotlin check`, which must still pass on a machine without an emulator.
 */
@TaskAction
fun runInstrumentedTest(
    // Produced by './kotlin build'; Amper's Android build task declares no output, so these
    // inputs cannot create a task dependency.
    @Input(inferTaskDependency = false) apk: Path,
    @Input(inferTaskDependency = false) sources: List<Path>,
) {
    if (!apk.exists()) {
        println("SKIPPED androidInstrumented: $apk is missing; run './kotlin build -m androidInstrumented' first")
        return
    }
    val built = Files.getLastModifiedTime(apk).toInstant()
    val stale = sources.asSequence()
        .flatMap { it.walkSources() }
        .filter { Files.isRegularFile(it) && it.lastModifiedInstant() > built }
        .firstOrNull()
    if (stale != null) {
        error("instrumented APK is stale: $stale is newer than the APK (built $built). Run './kotlin build -m androidInstrumented'")
    }
    println("using ${apk.name} (built $built, ${apk.fileSize()} bytes)")

    // A non-zero exit here (e.g. no adb server) is the "no device" case, not an error.
    val devices = adb(listOf("devices"), failureIsFatal = false)
        ?: run {
            println("SKIPPED androidInstrumented: adb not found on PATH")
            return
        }
    val serial = System.getenv("ANDROID_SERIAL")
        ?: devices.lineSequence()
            .map { it.trim() }
            .firstOrNull { it.endsWith("\tdevice") }
            ?.substringBefore('\t')
    if (serial == null) {
        println("SKIPPED androidInstrumented: no device in 'adb devices'")
        return
    }

    println("installing ${apk.name} on $serial")
    val install = adb(listOf("-s", serial, "install", "-r", apk.toString()))
        ?: error("adb install failed")
    check("Success" in install) { "adb install failed on $serial:\n$install" }

    println("running $COMPONENT on $serial")
    val output = adb(listOf("-s", serial, "shell", "am", "instrument", "-w", "-r", COMPONENT))
        ?: error("adb shell am instrument failed")
    // am instrument always exits 0, so the verdict has to be read from the result, and the payload
    // proves this instrumentation actually ran instead of a leftover result code.
    val passed = "INSTRUMENTATION_CODE: -1" in output && "INSTRUMENTATION_RESULT: hdTiles=" in output
    check(passed) { "instrumented test failed on $serial:\n$output" }
    println(output.lineSequence().first { it.startsWith("INSTRUMENTATION_RESULT:") })
}

private fun Path.walkSources(): Sequence<Path> =
    if (!exists()) emptySequence()
    else if (Files.isDirectory(this)) Files.walk(this).use { stream ->
        stream.iterator().asSequence()
            // Test source sets are not in the app APK, so editing one is not staleness.
            .filterNot { path -> path.any { it.toString() == "test" || it.toString().startsWith("test@") } }
            .toList()
            .asSequence()
    } else {
        sequenceOf(this)
    }

private fun Path.lastModifiedInstant(): Instant = Files.getLastModifiedTime(this).toInstant()

/** Returns stdout+stderr, or null when the command cannot be started at all. */
private fun adb(args: List<String>, failureIsFatal: Boolean = true): String? {
    val process = try {
        ProcessBuilder(listOf("adb") + args).redirectErrorStream(true).start()
    } catch (_: java.io.IOException) {
        return null
    }
    val output = process.inputStream.bufferedReader().readText()
    if (!process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
        process.destroyForcibly()
        error("adb ${args.joinToString(" ")} timed out after ${TIMEOUT_SECONDS}s")
    }
    if (failureIsFatal && process.exitValue() != 0) error("adb ${args.joinToString(" ")} failed:\n$output")
    return output
}
