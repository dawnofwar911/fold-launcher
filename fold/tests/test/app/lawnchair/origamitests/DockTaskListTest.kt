package app.lawnchair.origamitests

import app.lawnchair.dock.DockShell
import app.lawnchair.dock.DockShellCommands
import app.lawnchair.dock.DockSplitMembers
import app.lawnchair.dock.DockSplitReplace
import app.lawnchair.dock.DockSplitSide
import app.lawnchair.dock.DockTask
import app.lawnchair.dock.DockTaskList
import app.lawnchair.dock.DockTaskRead
import app.lawnchair.dock.DockWindowsResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Origami Dock's task list (`DockTaskList`, `DockTaskRead`): every shell dump format it parses,
 * which task is kept on a split, a list the shell service cut (build 385: `am stack list` cut at
 * 16 KB, about 20 root tasks on One UI, so Settings, Messages and an old Spark task read as "has no
 * task") and how a missing app is explained from recents.
 */
class DockTaskListTest {
    private val homes = setOf("com.sec.android.app.launcher")
    private val origami = "dev.dawnofwar911.foldlauncher"
    private val settings = "com.android.settings"
    private val spotify = "com.spotify.music"

    /** One root task as One UI prints it: a header, a long configuration line, its task. */
    private fun root(id: Int, pkg: String, activity: String, visible: Boolean, bounds: String = "[0,0][2256,2504]"): String {
        val config = "  configuration={1.0 234mcc10mnc [en_GB] ldltr sw904dp w859dp h953dp 420dpi lrg land finger -keyb/v/h -nav/h " +
            "winConfig={ mBounds=Rect(0, 0 - 2256, 2504) mAppBounds=Rect(0, 0 - 2256, 2439) mMaxBounds=Rect(0, 0 - 2256, 2504) " +
            "mDisplayRotation=ROTATION_0 mWindowingMode=fullscreen mActivityType=standard mAlwaysOnTop=undefined mRotation=ROTATION_0 " +
            "mPopOver=false mFreeformTaskPinningState=0 mDexTaskDockingState=0 mDexCompatEnabled=0 mDexCompatUiPanelVisible=false} " +
            "s.4417 fontWeightAdjustment=0 ff=0 bf=0 bts=0 desktop/d dm/n dc/d ?dcm dcmf=0 multiWindowMode=fullscreen " +
            "SemDisplayDeviceType=0 sec.opt=0 themeSeq=0 mFlipFont=0 colorMode=0 assetsSeq=0}"
        return "RootTask id=$id bounds=$bounds displayId=0 userId=0\n$config\n" +
            "  taskId=$id: $pkg/$activity bounds=$bounds userId=0 visible=$visible topActivity=ComponentInfo{$pkg/$activity}\n"
    }

    /** 30 root tasks: Spotify | Origami split on top, Settings 25th (sent to the back by a replace). */
    private fun stackList(): String = buildString {
        append(root(9492, spotify, "com.spotify.music.MainActivity", true, "[1136,0][2256,2504]"))
        append(root(9674, origami, "app.lawnchair.ui.preferences.PreferenceActivity", true, "[0,0][1120,2504]"))
        for (i in 0 until 22) append(root(9000 + i, "com.example.app$i", "com.example.app$i.Main", false))
        append(root(8391, "com.sec.android.app.launcher", "com.android.quickstep.RecentsActivity", false))
        append(root(9667, settings, "com.android.settings.Settings", false))
        for (i in 22 until 26) append(root(9000 + i, "com.example.app$i", "com.example.app$i.Main", false))
    }

    /** What the 16 KB cap gave: the first 16384 chars and the service's mark. */
    private fun cut(out: String, max: Int = 16 * 1024): String =
        out.substring(0, minOf(max, out.length)) + "\n" + DockShellCommands.TRUNCATED_MARK + "$max bytes]"

    private class Format(val name: String, val dump: String, val ids: List<Int>)

    @Test fun everyShellFormatParses() {
        val formats = listOf(
            Format(
                "am stack list (root task headers + task lines)",
                """
                RootTask id=12 bounds=[0,0][2256,2504] displayId=0 userId=0
                  taskId=812: com.android.chrome/com.google.android.apps.chrome.Main bounds=[0,0][2256,2504] userId=0 visible=true topActivity=ComponentInfo{com.android.chrome/org.chromium.chrome.browser.ChromeTabbedActivity}
                RootTask id=11 bounds=[0,0][2256,2504] displayId=0 userId=0
                  taskId=790: com.hark.android/com.hark.android.MainActivity bounds=[0,0][2256,2504] userId=0 visible=false topActivity=ComponentInfo{com.hark.android/com.hark.android.MainActivity}
                """.trimIndent(),
                listOf(812, 790),
            ),
            Format(
                "dumpsys activity Task{} lines (home tasks left out)",
                """
                  * Task{e3f1a2 #812 type=standard A=10171:com.android.chrome U=0 visible=true visibleRequested=true mode=fullscreen translucent=false sz=1}
                  * Task{c0ffee #1 type=home A=10045:com.sec.android.app.launcher U=0 visible=false mode=fullscreen}
                  * Task{abc123 #790 type=standard A=10333:com.hark.android U=0 visible=false mode=fullscreen}
                """.trimIndent(),
                listOf(812, 790),
            ),
            Format(
                "build 332 drag: bare task lines",
                """
                  taskId=9499: com.hark.android/com.hark.android.MainActivity bounds=[0,0][1120,2504] userId=0 visible=true
                  taskId=9500: com.readdle.spark/com.readdle.spark.app.SparkActivity bounds=[1136,0][2256,2504] userId=0 visible=true
                  taskId=8391: com.sec.android.app.launcher/com.android.quickstep.RecentsActivity bounds=[0,0][2256,2504] userId=0 visible=false
                """.trimIndent(),
                listOf(9499, 9500, 8391),
            ),
            Format(
                "build 385: dumpsys activity recents",
                """
                ACTIVITY MANAGER RECENT TASKS (dumpsys activity recents)
                  Recent tasks:
                  * Recent #0: Task{2b3c1d #9674 type=standard A=10283:dev.dawnofwar911.foldlauncher U=0 visible=true visibleRequested=true mode=multi-window translucent=false sz=1}
                  * Recent #1: Task{7f00aa #9667 type=standard A=1000:com.android.settings U=0 visible=false visibleRequested=false mode=fullscreen translucent=false sz=1}
                  * Recent #2: Task{11aa22 #8391 type=home A=10120:com.sec.android.app.launcher U=0 visible=false mode=fullscreen sz=1}
                """.trimIndent(),
                listOf(9674, 9667),
            ),
        )
        for (f in formats) assertEquals(f.name, f.ids, DockTaskList.parse(f.dump).map { it.id })

        val stack = DockTaskList.parse(formats[0].dump)
        assertEquals(true, DockTaskList.taskOf(stack, "com.android.chrome")?.visible)
        assertEquals(790, DockTaskList.taskOf(stack, "com.hark.android")?.id)
        assertNull(DockTaskList.taskOf(stack, "com.whatsapp"))
        val dump = DockTaskList.parse(formats[1].dump)
        assertEquals("com.hark.android", dump[1].pkg)
        assertEquals(false, dump[1].visible)
        val drag = DockTaskList.parse(formats[2].dump)
        assertEquals(2, DockTaskList.visibleCount(drag))
        // build 332: Settings not in the drag's list, so it is started behind the split
        assertTrue(DockSplitReplace.decide(DockWindowsResult.SPLIT, drag, settings, "com.hark.android", DockSplitSide.RIGHT, DockSplitMembers(), 0, homes) is DockSplitReplace.Decision.LaunchBehind)
        assertEquals(DockTask(9667, settings, false), DockTaskList.parse(formats[3].dump)[1])
    }

    @Test fun theKeptTaskIsTheOneThatWasOnTheSplitNeverAHome() {
        val stack = """
              taskId=9560: com.spotify.music/com.spotify.music.MainActivity bounds=[0,0][2256,2504] userId=0 visible=true
              taskId=9546: dev.dawnofwar911.foldlauncher/app.lawnchair.LawnchairLauncher bounds=[0,0][2256,2504] userId=0 visible=false
              taskId=9553: dev.dawnofwar911.foldlauncher/app.lawnchair.ui.preferences.PreferenceActivity bounds=[0,0][2256,2504] userId=0 visible=false
        """.trimIndent()
        val tasks = DockTaskList.parse(stack)
        assertEquals("app.lawnchair.LawnchairLauncher", tasks[1].activity)
        // known from the drag: that task
        assertEquals(9553, DockTaskList.keepTask(tasks, "dev.dawnofwar911.foldlauncher", 9553)?.id)
        // not known: the newest one that isn't Origami's home
        assertEquals(9553, DockTaskList.keepTask(tasks, "dev.dawnofwar911.foldlauncher", null)?.id)
        // never the app on screen
        assertNull(DockTaskList.keepTask(tasks, "com.spotify.music", null))
    }

    @Test fun aCutListSaysSoAndMissesTasks() {
        // a root task is about 800 bytes, so 16 KB held about 20
        val one = root(9667, settings, "com.android.settings.Settings", false).length
        assertTrue("root task $one chars", one in 650..1100)
        assertTrue(16 * 1024 / one in 15..25)
        assertTrue(DockShellCommands.isTruncated("x\n[dock shell: output truncated at 16384 bytes]"))
        assertFalse(DockShellCommands.isTruncated("taskId=1: a/b visible=true"))
        val out = stackList()
        assertTrue(out.length > 16 * 1024)
        val read = DockTaskRead.of(cut(out), "am stack list")
        assertTrue(read.truncated)
        assertTrue(read.tasks.size in 15..22)
        assertTrue(read.tasks.none { it.pkg == settings })
        assertTrue(read.describe().contains("CUT"))
        // and what it led to in 385: "has no task", start it behind the split
        val d = DockSplitReplace.decide(DockWindowsResult.SPLIT, read.tasks, settings, spotify, DockSplitSide.LEFT, DockSplitMembers(), 0, homes)
        assertTrue(d is DockSplitReplace.Decision.LaunchBehind)
    }

    @Test fun theWholeListFindsSettingsAndMovesItsTask() {
        // the long-output room holds hundreds of tasks
        val one = root(9667, settings, "com.android.settings.Settings", false).length
        assertTrue(DockShell.LONG_OUTPUT / one >= 150)
        val read = DockTaskRead.of(stackList(), "am stack list")
        assertFalse(read.truncated)
        assertEquals(30, read.tasks.size)
        assertTrue(read.describe().contains("whole"))
        val d = DockSplitReplace.decide(DockWindowsResult.SPLIT, read.tasks, settings, spotify, DockSplitSide.LEFT, DockSplitMembers(), 0, homes)
        assertEquals(DockSplitReplace.Decision.Move::class, d::class)
        assertEquals(9667, (d as DockSplitReplace.Decision.Move).task.id)
        assertEquals(setOf(9492, 9674), d.splitTasks.map { it.id }.toSet())
    }

    @Test fun aMissingAppIsExplainedFromRecents() {
        val whole = DockTaskRead(listOf(DockTask(9492, spotify, true), DockTask(9674, origami, true)), "am stack list", 2000, false)
        val cutRead = whole.copy(truncated = true)
        val recents = listOf(DockTask(9674, origami, true), DockTask(9667, settings, false))
        assertTrue(DockTaskList.explainMissing(settings, cutRead, recents).contains("the list was cut"))
        assertTrue(DockTaskList.explainMissing(settings, whole, recents).contains("not running"))
        assertTrue(DockTaskList.explainMissing("com.readdle.spark", whole, recents).contains("no task at all"))
        assertTrue(DockTaskList.explainMissing(settings, whole, null).contains("recents unread"))
    }
}
