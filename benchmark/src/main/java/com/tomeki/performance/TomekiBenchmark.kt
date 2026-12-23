@file:OptIn(androidx.benchmark.macro.ExperimentalMetricApi::class, androidx.benchmark.macro.ExperimentalMacrobenchmarkApi::class)

package com.tomeki.performance

import android.content.Intent
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.MemoryUsageMetric
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Before
import org.junit.Rule
import org.junit.Test

private const val APP = "com.tomeki.reader.benchmark"
private const val ENTRY = "org.koitharu.kotatsu.performance.SamplesActivity"
private const val ROOT = "org.koitharu.kotatsu.main.ui.MainActivity"
private const val TIMEOUT = 15_000L
private val book = By.descStartsWith("Sample ")

// Resetting compilation can reinstall the target and discard the seed on Android 12.
// Use the current install by default. An explicit profile run requires a bundled ART profile.
private fun compilationMode(): CompilationMode =
    if (InstrumentationRegistry.getArguments().getString("profile") == "true") {
        CompilationMode.Partial(baselineProfileMode = androidx.benchmark.macro.BaselineProfileMode.Require)
    } else {
        CompilationMode.Ignore()
    }

private fun prepareSamples() {
    val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
    device.wakeUp()
    device.executeShellCommand("am start -S -n $APP/$ENTRY")
    check(device.wait(Until.hasObject(By.text("Samples ready")), 60_000)) { "Fixture setup failed" }
    device.pressHome()
}

private fun MacrobenchmarkScope.launch(screen: String) {
    if (screen == "home") {
        startActivityAndWait(Intent(Intent.ACTION_MAIN).setClassName(APP, ROOT))
    } else {
        startActivityAndWait(Intent().setClassName(APP, ENTRY).putExtra("screen", screen))
    }
    when (screen) {
        "library" -> check(device.wait(Until.hasObject(book), TIMEOUT)) { "Library missing" }
        "reader" -> {
            check(device.wait(Until.hasObject(By.res(APP, "container")), TIMEOUT)) { "Reader missing" }
            check(device.wait(Until.gone(By.res(APP, "layout_loading")), TIMEOUT))
            val hint = device.wait(Until.findObject(By.res("com.android.systemui", "immersive_cling_title")), 800)
            if (hint != null) device.findObject(By.res("com.android.systemui", "ok"))?.click()
            check(device.wait(Until.hasObject(By.res(APP, "ssiv")), TIMEOUT)) { "No page image" }
        }
    }
    device.waitForIdle(1500)
}

private fun MacrobenchmarkScope.scrollLibrary() {
    val w = device.displayWidth
    val h = device.displayHeight
    val first = device.findObject(book).contentDescription
    repeat(5) { device.swipe(w / 2, h * 4 / 5, w / 2, h / 4, 28) }
    device.waitForIdle(2000)
    check(device.findObject(book)?.contentDescription.let { it != null && it != first }) { "Grid did not scroll" }
}

private fun MacrobenchmarkScope.details() {
    val title = device.findObject(book)
    val name = title.contentDescription.substringBefore(',')
    title.click()
    check(device.wait(Until.hasObject(By.text(name)), TIMEOUT)) { "Details failed to open" }
    device.waitForIdle(1500)
    device.pressBack()
    check(device.wait(Until.hasObject(book), TIMEOUT))
    device.waitForIdle(1500)
}

private fun MacrobenchmarkScope.turnPages() {
    val w = device.displayWidth
    val h = device.displayHeight
    repeat(5) {
        device.swipe(w * 4 / 5, h / 2, w / 5, h / 2, 32)
        device.waitForIdle(600)
    }
    check(device.hasObject(By.res(APP, "ssiv"))) { "Reader no longer visible" }
}

class TomekiBenchmark {
    @get:Rule val rule = MacrobenchmarkRule()
    private val runs = InstrumentationRegistry.getArguments().getString("runs")?.toIntOrNull()?.coerceIn(1, 30) ?: 5

    @Before fun prepare() = prepareSamples()

    @Test fun coldStartup() = rule.measureRepeated(
        packageName = APP,
        metrics = listOf(StartupTimingMetric(), MemoryUsageMetric(MemoryUsageMetric.Mode.Max)),
        iterations = runs,
        startupMode = StartupMode.COLD,
        compilationMode = compilationMode(),
        setupBlock = { pressHome() },
    ) { startActivityAndWait(Intent(Intent.ACTION_MAIN).setClassName(APP, ROOT)) }

    @Test fun largeLibrary() = frames("library") { scrollLibrary() }
    @Test fun coverToDetails() = frames("library") { details() }
    @Test fun readerSwipes() = frames("reader") { turnPages() }

    @Test fun localSuggestions() = sampleOperation("search")
    @Test fun selectiveRestore() = sampleOperation("restore")

    private fun sampleOperation(operation: String) = frames(operation) {
        val control = device.wait(Until.findObject(By.text("Run sample")), 60_000)
        checkNotNull(control) { "Sample preparation failed" }.click()
        check(device.wait(Until.hasObject(By.text("Sample verified")), 60_000)) { "Sample check failed" }
    }

    private fun frames(screen: String, action: MacrobenchmarkScope.() -> Unit) = rule.measureRepeated(
        packageName = APP,
        metrics = listOf(FrameTimingMetric(), MemoryUsageMetric(MemoryUsageMetric.Mode.Max)),
        iterations = runs,
        compilationMode = compilationMode(),
        setupBlock = { killProcess(); launch(screen) },
        measureBlock = action,
    )
}

class GenerateProfile {
    @get:Rule val rule = BaselineProfileRule()

    @Before fun prepare() = prepareSamples()

    @Test fun criticalJourneys() = rule.collect(
        packageName = APP,
        maxIterations = 5,
        filterPredicate = { !it.contains("Lorg/koitharu/kotatsu/performance/") },
    ) {
        pressHome()
        launch("home")
        launch("library")
        details()
        scrollLibrary()
        launch("reader")
        turnPages()
    }
}

/** Functional assertions are separate from timed blocks so screenshots never affect frame metrics. */
class TomekiInteractions {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device = UiDevice.getInstance(instrumentation)
    private val page = By.res(APP, "ssiv")

    @Before fun prepare() = prepareSamples()

    @Test fun multiSelectAndReturn() {
        device.executeShellCommand("am start -S -n $APP/$ENTRY --es screen library")
        check(device.wait(Until.hasObject(book), TIMEOUT))
        val w = device.displayWidth
        val h = device.displayHeight
        val initial = device.findObject(book).contentDescription
        device.swipe(w / 2, h * 4 / 5, w / 2, h / 4, 26)
        device.waitForIdle(3000)
        val visible = device.findObjects(book).filter { it.visibleCenter.y in h / 4..h * 3 / 4 }
        check(visible.size >= 2)
        val first = By.desc(visible[0].contentDescription)
        val second = By.desc(visible[1].contentDescription)
        val anchor = device.findObject(book).contentDescription
        check(anchor != initial)
        val title = visible[0].contentDescription.substringBefore(',')
        visible[0].click()
        check(device.wait(Until.hasObject(By.text(title)), TIMEOUT))
        device.pressBack()
        check(device.wait(Until.hasObject(first), TIMEOUT))
        device.waitForIdle(2000)
        check(device.findObject(book).contentDescription == anchor)
        device.findObject(first).longClick()
        check(device.wait(Until.hasObject(By.desc(device.findObject(first).contentDescription).checked(true)), TIMEOUT))
        device.findObject(second).click()
        check(device.wait(Until.hasObject(By.text("2")), TIMEOUT))
        check(device.findObject(first).isChecked && device.findObject(second).isChecked)
        device.pressBack()
        check(device.wait(Until.gone(By.text("2")), TIMEOUT))
    }

    @Test fun pinchAndTurnPage() {
        device.executeShellCommand("am start -S -n $APP/$ENTRY --es screen reader")
        check(device.wait(Until.hasObject(page), TIMEOUT))
        val hint = device.wait(Until.findObject(By.res("com.android.systemui", "immersive_cling_title")), 1000)
        if (hint != null) device.findObject(By.res("com.android.systemui", "ok"))?.click()
        check(device.wait(Until.gone(By.res(APP, "layout_loading")), TIMEOUT))
        device.waitForIdle(2000)
        val original = samplePage()
        device.findObject(page).pinchOpen(0.65f, 700)
        device.waitForIdle(2000)
        val enlarged = samplePage()
        check(difference(original, enlarged) > 5) { "Pinch did not change the sample image" }
        device.findObject(page).pinchClose(0.85f, 700)
        device.waitForIdle(2000)
        check(difference(original, samplePage()) < difference(original, enlarged)) {
            "Pinching back did not restore the image"
        }
        val w = device.displayWidth
        val h = device.displayHeight
        device.swipe(w * 4 / 5, h / 2, w / 5, h / 2, 32)
        device.waitForIdle(2000)
        // The local fixture uses a different solid background for every page.
        check(difference(original, samplePage()) > original.size / 2) { "Page did not advance after zoom" }
    }

    private fun difference(a: IntArray, b: IntArray) = a.indices.count { a[it] != b[it] }

    private fun samplePage(): IntArray {
        check(device.hasObject(page))
        val bitmap = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
        return try {
            // Sample the middle of the numbered page away from system bars and reader overlays.
            IntArray(64 * 32) { i ->
                bitmap.getPixel((i % 64 + 1) * bitmap.width / 65, (i / 64 + 16) * bitmap.height / 64)
            }
        } finally {
            bitmap.recycle()
        }
    }
}
