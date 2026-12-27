package io.github.varunvf.player.phone

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Point
import android.media.MediaScannerConnection
import android.os.Environment
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.regex.Pattern
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement

/**
 * Earshot on a phone, as a person would use it. Everything is found by its words, or by what a screen reader calls it,
 * and never by its place, so moving things around on a screen doesn't break the tests.
 *
 * Each test starts with Earshot as it is when it's just been installed, and fails if Earshot crashed or froze.
 */
class Phone : TestRule {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = InstrumentationRegistry.getArguments().getString("app") ?: "io.github.varunvf.player"
    private val out = checkNotNull(instrumentation.context.getExternalFilesDir(null))
    private var test = ""
    val device: UiDevice = UiDevice.getInstance(instrumentation)

    override fun apply(base: Statement, description: Description) = object : Statement() {
        override fun evaluate() {
            test = description.methodName
            device.wakeUp()
            shell("wm dismiss-keyguard")
            shell("logcat -b all -c")
            shell("pm clear $app")
            device.setOrientationPortrait()
            try {
                base.evaluate()
                checkRunning()
            } catch (e: Throwable) {
                val screen = words()
                picture("failed")
                File(out, "$test-log.txt").writeText(shell("logcat -d -t 3000"))
                // The crash says more than what was missing from the screen because of it.
                throw AssertionError("${problem() ?: e.message}\nThe screen said: $screen", e)
            } finally {
                shell("am force-stop $app")
            }
        }
    }

    private fun words(): String = runCatching {
        device.findObjects(By.pkg(Pattern.compile("(?!com.android.systemui).*")))
            .flatMap { listOfNotNull(it.text, it.contentDescription) }.filter { it.isNotBlank() }.distinct().joinToString(" | ") { it.take(80) }
    }.getOrElse { "$it" }

    /** What went wrong with the app itself, or null. */
    private fun problem(): String? {
        val crash = shell("logcat -d -b crash")
        if (app in crash) return "Earshot crashed:\n$crash"
        val frozen = shell("logcat -d -b system,main -s ActivityManager:E").lines().dropWhile { "ANR in $app" !in it }
        return if (frozen.isEmpty()) null else "Earshot froze:\n${frozen.take(40).joinToString("\n")}"
    }

    fun checkRunning() {
        problem()?.let { throw AssertionError(it) }
    }

    fun shell(command: String): String = device.executeShellCommand(command)

    /** Keeps a picture of the screen, to look at after the tests. */
    fun picture(name: String) {
        runCatching { device.takeScreenshot(File(out, "$test-$name.png")) }
    }

    // Opening it

    fun open() {
        val intent = checkNotNull(instrumentation.context.packageManager.getLaunchIntentForPackage(app)) { "$app isn't installed" }
        instrumentation.context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        checkNotNull(waitFor(LONG_MS) { device.findObject(By.pkg(app)) }) { "Earshot didn't open" }
    }

    /** Opens Earshot with two songs in its library, going through the screens of a first run. */
    fun openWithSongs() {
        put("paper-boats.mp3", MUSIC)
        put("night-ferry.mp3", MUSIC)
        open()
        tap("Continue")
        tap("Yes, show me what's there")
        allow()
        see("Audio found in these folders", LONG_MS)
        see("Music")
        tap("Import 2 songs")
        see("Paper Boats", LONG_MS)
        see("Night Ferry")
    }

    /** Opens the player with a song playing. */
    fun openPlayer(song: String = "Paper Boats") {
        tap(song)
        see("Pause")
        see("Next song") // Only the small player has this here, below the list, which has the song too.
        checkNotNull(waitFor(USUAL_MS) { all(exactly(song)).takeIf { it.size > 1 } }) { "$song isn't playing" }
        tapLowest(song)
        see("Position in the song")
    }

    /** Says yes to Android's question about a permission. Older versions word it in another way. */
    fun allow() {
        val yes = By.res(Pattern.compile(".*:id/permission_allow(_foreground_only)?_button"))
        checkNotNull(waitFor(LONG_MS) { device.findObject(yes) }) { "Android didn't ask for permission" }
        // Android ignores a tap while the question is still coming up, so this taps until it's gone.
        checkNotNull(waitFor(LONG_MS) { device.findObject(yes)?.click()?.let { SystemClock.sleep(500); null } ?: true.takeIf { !device.hasObject(yes) } }) { "Android's question stayed" }
    }

    /** Copies one of the tests' own files to the phone's storage. */
    fun put(name: String, folder: String) {
        val copy = File(out, name)
        instrumentation.context.assets.open(name).use { from -> copy.outputStream().use { from.copyTo(it) } }
        shell("mkdir -p /sdcard/$folder")
        shell("cp $copy /sdcard/$folder/$name")
        copy.delete()
        val listed = CountDownLatch(1)
        MediaScannerConnection.scanFile(instrumentation.context, arrayOf("${Environment.getExternalStorageDirectory()}/$folder/$name"), null) { _, _ -> listed.countDown() }
        check(listed.await(20, TimeUnit.SECONDS)) { "Android didn't list $name" }
    }

    /** Picks a file from Downloads in Android's own file picker. */
    fun pickDownload(name: String) {
        val file = By.text(name)
        if (waitFor(SHORT_MS) { device.findObject(file) } == null) {
            tapIn(By.desc("Show roots"))
            tapIn(By.text(Pattern.compile("Downloads?")))
        }
        tapIn(file)
    }

    private fun tapIn(what: BySelector) = checkNotNull(waitFor(LONG_MS) { device.findObject(what) }) { "$what isn't there" }.click()

    // Looking

    private fun all(words: Pattern): List<UiObject2> =
        device.findObjects(By.pkg(app).text(words)) + device.findObjects(By.pkg(app).desc(words))

    private fun <T : Any> waitFor(ms: Long, look: () -> T?): T? {
        val until = SystemClock.uptimeMillis() + ms
        while (true) {
            // Things can go while they're being looked at.
            val found = try { look() } catch (_: StaleObjectException) { null }
            if (found != null || SystemClock.uptimeMillis() > until) return found
            // Covers Earshot when something else on a slow phone is stuck. If it's Earshot that is, the log says so too.
            device.findObject(By.res("android:id/aerr_wait"))?.click()
            SystemClock.sleep(100)
        }
    }

    fun isShown(words: String): Boolean = all(exactly(words)).isNotEmpty()

    /** Waits for something with exactly these [words]. */
    fun see(words: String, ms: Long = USUAL_MS) = see(exactly(words), ms)

    fun see(words: Pattern, ms: Long = USUAL_MS) {
        waitFor(ms) { all(words).firstOrNull() } ?: throw AssertionError("“${words.pattern().substringAfter("\\Q").substringBefore("\\E")}” isn't on the screen")
    }

    fun seeNo(words: String, ms: Long = USUAL_MS) {
        waitFor(ms) { if (isShown(words)) null else true } ?: throw AssertionError("“$words” is still on the screen")
    }

    /** Waits for the bar along the top that shows Earshot is working on something, such as lining a score up with its song. */
    fun seeItsDone() {
        waitFor(LONG_MS) { if (device.hasObject(By.pkg(app).clazz("android.widget.ProgressBar"))) null else true }
            ?: throw AssertionError("Earshot is still working on something")
    }

    // Touching

    /** Taps what has these [words], scrolling to it if it's further down or up. */
    fun tap(words: String) = tap(words) { it.first() }

    /** For when the same words are on the screen twice, such as on a button and in the menu that it opens below it. */
    fun tapLowest(words: String) = tap(words) { found -> found.maxBy { it.visibleBounds.top } }

    private fun tap(words: String, pick: (List<UiObject2>) -> UiObject2) {
        val done = waitFor(USUAL_MS) {
            all(exactly(words)).takeIf { it.isNotEmpty() }?.let(pick)?.takeIf { it.isEnabled && isStill(it) }?.click()
        }
        if (done != null) return
        scrollTo(words)
        waitFor(USUAL_MS) { all(exactly(words)).takeIf { it.isNotEmpty() }?.let(pick)?.takeIf(::isStill)?.click() }
            ?: throw AssertionError("“$words” isn't on the screen")
    }

    /** Whether [thing] has stopped moving, such as when the keyboard pushes a dialog up. A tap would miss it until then. */
    private fun isStill(thing: UiObject2): Boolean {
        val before = thing.visibleBounds
        SystemClock.sleep(STILL_MS)
        return thing.visibleBounds == before
    }

    /** Scrolls down, up, and then along a row such as the Library's, until something has these [words]. */
    fun scrollTo(words: String) {
        for (direction in listOf(Direction.DOWN, Direction.UP)) {
            repeat(MOST_SCROLLS) {
                if (isShown(words)) return
                val list = device.findObjects(By.pkg(app).scrollable(true)).maxByOrNull { it.visibleBounds.height() } ?: return
                try { list.scroll(direction, 0.6f) } catch (_: StaleObjectException) { }
                pause(SETTLE_MS)
            }
        }
        for (direction in listOf(Direction.RIGHT, Direction.LEFT)) {
            repeat(MOST_SLIDES) {
                if (isShown(words)) return
                val row = device.findObjects(By.pkg(app).scrollable(true)).minByOrNull { it.visibleBounds.height() } ?: return
                try { row.scroll(direction, 0.6f) } catch (_: StaleObjectException) { }
                pause(SETTLE_MS)
            }
        }
    }

    /** Holds a finger near the top left of what has these [words], then moves it to the right. */
    fun holdAndDrag(words: String) {
        val area = checkNotNull(waitFor(USUAL_MS) { all(exactly(words)).maxByOrNull { it.visibleBounds.height() } }) { "“$words” isn't on the screen" }.visibleBounds
        val y = area.top + area.height() / 4
        // Staying put first is what makes it a hold. Each step takes 5 ms.
        val hold = List(4) { Point(area.left + area.width() / 4, y) }
        device.swipe((hold + Point(area.left + area.width() * 3 / 4, y)).toTypedArray(), 100)
    }

    /** Turns on or off the switch beside these [words]. */
    fun flip(words: String) {
        if (!isShown(words)) scrollTo(words)
        waitFor(USUAL_MS) {
            val beside = all(exactly(words)).firstOrNull()?.visibleCenter?.y
            device.findObjects(By.pkg(app).checkable(true)).firstOrNull { beside != null && beside in it.visibleBounds.top..it.visibleBounds.bottom }?.takeIf(::isStill)?.click()
        } ?: throw AssertionError("There's no switch beside “$words”")
    }

    /** Copies [text], as if from a website, for the bigger boxes that have a Paste button. */
    fun copy(text: String) = instrumentation.runOnMainSync {
        instrumentation.context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Copied", text))
    }

    /** Fills in the box that's on the screen. */
    fun type(text: String) {
        val box = By.pkg(app).clazz("android.widget.EditText")
        waitFor(USUAL_MS) { device.findObject(box)?.also { it.text = text } } ?: throw AssertionError("There's no box to type in")
        // The keyboard can take a while to come up, and moves the dialog when it does. A tap at that moment would miss.
        waitFor(SHORT_MS) { device.findObject(By.pkg(Pattern.compile(".*inputmethod.*"))) }
    }

    fun menu(of: String, item: String) {
        tap(of)
        tap(item)
    }

    fun back() {
        device.waitForIdle()
        device.pressBack()
        device.waitForIdle()
    }

    fun turnSideways() = device.setOrientationLandscape()

    fun turnBack() = device.setOrientationPortrait()

    /** Lets the app carry on, for things that show nothing on the screen when they're done. */
    fun pause(ms: Long) = SystemClock.sleep(ms)

    companion object {
        const val MUSIC = "Music"
        const val DOWNLOADS = "Download"
        const val SHORT_MS = 4_000L
        const val USUAL_MS = 10_000L

        /** The simulated phones are slow, above all the first time that something's opened. */
        const val LONG_MS = 40_000L
        /** A tap on a list that's still moving only stops it. */
        private const val SETTLE_MS = 700L
        private const val STILL_MS = 300L
        private const val MOST_SCROLLS = 12
        private const val MOST_SLIDES = 3

        /** Words above which a chord can go have a space after them, which nobody sees. */
        fun exactly(words: String): Pattern = Pattern.compile(Pattern.quote(words) + "\\s?")

        fun containing(words: String): Pattern = Pattern.compile(".*" + Pattern.quote(words) + ".*", Pattern.DOTALL)
    }
}
