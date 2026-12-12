package com.sourcespool.android.engine

import android.system.Os
import java.io.File

data class ProcStatEntry(
    val pid: Int,
    val ppid: Int,
    val comm: String,
)

object ProcessTreeKiller {
    fun parseStatLine(statContent: String): ProcStatEntry? {
        val trimmed = statContent.trim()
        if (trimmed.isEmpty()) return null
        val firstParen = trimmed.indexOf('(')
        val lastParen = trimmed.lastIndexOf(')')
        if (firstParen <= 0 || lastParen <= firstParen) return null

        val pid = trimmed.substring(0, firstParen).trim().toIntOrNull() ?: return null
        val comm = trimmed.substring(firstParen + 1, lastParen)
        val remainder = trimmed.substring(lastParen + 1).trim()
        if (remainder.isEmpty()) return null

        val fields = remainder.split(Regex("\\s+"))
        // Field 0 is process state (R/S/Z/etc.), field 1 is ppid.
        val ppid = fields.getOrNull(1)?.toIntOrNull() ?: return null
        return ProcStatEntry(pid = pid, ppid = ppid, comm = comm)
    }

    fun readProcEntries(procRoot: File = File("/proc")): List<ProcStatEntry> {
        val dirs = procRoot.listFiles() ?: return emptyList()
        val entries = ArrayList<ProcStatEntry>()
        for (dir in dirs) {
            val name = dir.name
            if (name.isEmpty() || !name.all { it in '0'..'9' }) continue
            if (!dir.isDirectory) continue
            val statFile = File(dir, "stat")
            try {
                if (!statFile.isFile) continue
                val content = statFile.readText(Charsets.UTF_8)
                parseStatLine(content)?.let { entries.add(it) }
            } catch (_: Exception) {
                // Process may exit or deny /proc read between listing and reading.
            }
        }
        return entries
    }

    fun collectChildrenMap(procRoot: File = File("/proc")): Map<Int, List<Int>> {
        val map = HashMap<Int, MutableList<Int>>()
        for (entry in readProcEntries(procRoot)) {
            map.getOrPut(entry.ppid) { ArrayList() }.add(entry.pid)
        }
        for (children in map.values) {
            children.sort()
        }
        return map
    }

    fun collectDescendantsBottomUp(
        rootPid: Int,
        procRoot: File = File("/proc"),
    ): List<Int> {
        val childrenMap = collectChildrenMap(procRoot)
        val result = ArrayList<Int>()
        val visited = HashSet<Int>()
        visited.add(rootPid)

        fun dfs(pid: Int) {
            val children = childrenMap[pid].orEmpty()
            for (child in children) {
                if (visited.add(child)) {
                    dfs(child)
                    result.add(child)
                }
            }
        }

        dfs(rootPid)
        return result
    }

    fun collectProcessTreeBottomUp(
        rootPid: Int,
        procRoot: File = File("/proc"),
    ): List<Int> = collectDescendantsBottomUp(rootPid, procRoot) + rootPid

    fun collectMatchingSubtreesBottomUp(
        parentPid: Int,
        commPrefixes: Set<String>,
        procRoot: File = File("/proc"),
    ): List<Int> {
        val entries = readProcEntries(procRoot)
        val childrenMap = HashMap<Int, MutableList<Int>>()
        val directMatches = ArrayList<Int>()
        for (entry in entries) {
            childrenMap.getOrPut(entry.ppid) { ArrayList() }.add(entry.pid)
            if (entry.ppid == parentPid && commPrefixes.any { prefix -> entry.comm.startsWith(prefix) }) {
                directMatches.add(entry.pid)
            }
        }
        for (children in childrenMap.values) {
            children.sort()
        }

        val result = ArrayList<Int>()
        val visited = HashSet<Int>()

        fun dfs(pid: Int) {
            val children = childrenMap[pid].orEmpty()
            for (child in children) {
                if (visited.add(child)) {
                    dfs(child)
                    result.add(child)
                }
            }
        }

        for (matchPid in directMatches.sorted()) {
            if (visited.add(matchPid)) {
                dfs(matchPid)
                result.add(matchPid)
            }
        }
        return result
    }

    fun terminatePids(
        pids: List<Int>,
        signal: Int = 9,
        sender: (Int, Int) -> Unit = { pid, sig -> Os.kill(pid, sig) },
    ): Int {
        var signaled = 0
        for (pid in pids) {
            val ok = runCatching { sender(pid, signal) }.isSuccess
            if (ok) signaled += 1
        }
        return signaled
    }

    fun extractPid(process: Process): Int? {
        runCatching {
            val method = process.javaClass.getMethod("pid")
            val value = method.invoke(process)
            if (value is Number) return value.toInt()
        }
        var cls: Class<*>? = process.javaClass
        while (cls != null) {
            try {
                val field = cls.getDeclaredField("pid")
                field.isAccessible = true
                val value = field.get(process)
                if (value is Number) return value.toInt()
            } catch (_: Exception) {
            }
            cls = cls.superclass
        }
        return null
    }
}
