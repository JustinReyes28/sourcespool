package com.sourcespool.android.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ProcessTreeKillerTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun parsesStatLinesWithSpacesAndParenthesesInComm() {
        val entry = ProcessTreeKiller.parseStatLine("4321 (yt-dlp (py) worker) S 1000 4321 1000 0 -1 4194304")
        assertEquals(ProcStatEntry(pid = 4321, ppid = 1000, comm = "yt-dlp (py) worker"), entry)

        assertNull(ProcessTreeKiller.parseStatLine(""))
        assertNull(ProcessTreeKiller.parseStatLine("not-a-pid (proc) S 1"))
    }

    @Test
    fun collectsDescendantsBottomUpFromFakeProcTree() {
        val proc = tempFolder.newFolder("proc")
        fun writeProc(pid: Int, comm: String, ppid: Int) {
            val dir = proc.resolve(pid.toString())
            dir.mkdirs()
            dir.resolve("stat").writeText("$pid ($comm) S $ppid $pid $ppid 0 -1 0\n")
        }

        writeProc(100, "app", 1)
        writeProc(200, "libpython.so", 100)
        writeProc(300, "libqjs.so", 200)
        writeProc(400, "libffmpeg.so", 200)
        writeProc(401, "helper (worker)", 400)
        writeProc(999, "unrelated", 1)

        val descendants = ProcessTreeKiller.collectDescendantsBottomUp(200, proc)
        // Children and grandchildren appear before parent 200, root 200 excluded
        assertTrue(descendants.indexOf(401) < descendants.indexOf(400))
        assertEquals(setOf(300, 400, 401), descendants.toSet())

        val fullTree = ProcessTreeKiller.collectProcessTreeBottomUp(200, proc)
        assertEquals(200, fullTree.last())

        val matched = ProcessTreeKiller.collectMatchingSubtreesBottomUp(
            parentPid = 100,
            commPrefixes = setOf("libpython", "libffmpeg"),
            procRoot = proc,
        )
        assertEquals(listOf(300, 401, 400, 200), matched)
    }

    @Test
    fun handlesCyclesAndTerminatesInProvidedOrder() {
        val proc = tempFolder.newFolder("proc_cycle")
        proc.resolve("10").apply { mkdirs(); resolve("stat").writeText("10 (a) S 20 10 10") }
        proc.resolve("20").apply { mkdirs(); resolve("stat").writeText("20 (b) S 10 20 20") }

        val descendants = ProcessTreeKiller.collectDescendantsBottomUp(10, proc)
        assertEquals(listOf(20), descendants)

        val signaled = ArrayList<Pair<Int, Int>>()
        val count = ProcessTreeKiller.terminatePids(listOf(401, 400, 200), signal = 9) { pid, sig ->
            if (pid == 400) throw RuntimeException("ESRCH")
            signaled += pid to sig
        }
        assertEquals(2, count)
        assertEquals(listOf(401 to 9, 200 to 9), signaled)
    }
}
