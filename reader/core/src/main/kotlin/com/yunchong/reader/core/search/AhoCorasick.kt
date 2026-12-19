package com.yunchong.reader.core.search

/** 命中的一次模式出现。`end` 为 exclusive。 */
data class Occurrence(val pattern: Int, val start: Int, val end: Int)

/**
 * Aho-Corasick 多模式匹配：单遍扫描一次命中所有模式，复杂度 `O(n + 命中数)`，与模式个数无关。
 */
class AhoCorasick(patterns: List<String>) {

    private val children = ArrayList<HashMap<Char, Int>>()
    private val outIds = ArrayList<IntArray>()
    private var fail = IntArray(0)
    private val lengths: IntArray

    init {
        val valid = patterns.filter { it.isNotEmpty() }
        lengths = IntArray(valid.size) { valid[it].length }

        children.add(HashMap())
        outIds.add(IntArray(0))
        fail = IntArray(1)

        for ((pid, pattern) in valid.withIndex()) {
            var node = 0
            for (c in pattern) {
                val existing = children[node][c]
                node = if (existing != null) {
                    existing
                } else {
                    val id = children.size
                    children.add(HashMap())
                    outIds.add(IntArray(0))
                    fail = fail.copyOf(fail.size + 1)
                    children[node][c] = id
                    id
                }
            }
            outIds[node] = outIds[node] + pid
        }

        buildFailureLinks()
    }

    private fun buildFailureLinks() {
        val queue = ArrayDeque<Int>()
        for (child in children[0].values) {
            fail[child] = 0
            queue.addLast(child)
        }
        while (queue.isNotEmpty()) {
            val v = queue.removeFirst()
            val inherited = outIds[fail[v]]
            if (inherited.isNotEmpty()) outIds[v] = outIds[v] + inherited

            for ((c, u) in children[v]) {
                var f = fail[v]
                while (f != 0 && children[f][c] == null) f = fail[f]
                val candidate = children[f][c]
                fail[u] = if (candidate != null && candidate != u) candidate else 0
                queue.addLast(u)
            }
        }
    }

    fun findAll(text: CharSequence, limitPerPattern: Int = 50_000): List<Occurrence> {
        if (text.isEmpty() || lengths.isEmpty()) return emptyList()

        val result = ArrayList<Occurrence>()
        val counts = IntArray(lengths.size)
        var anySaturated = false
        var state = 0

        for (i in text.indices) {
            val c = text[i]
            while (state != 0 && children[state][c] == null) state = fail[state]
            state = children[state][c] ?: 0

            val ids = outIds[state]
            if (ids.isEmpty()) continue
            for (pid in ids) {
                if (counts[pid] >= limitPerPattern) {
                    anySaturated = true
                    continue
                }
                counts[pid]++
                val end = i + 1
                result.add(Occurrence(pid, end - lengths[pid], end))
            }
            if (anySaturated && counts.all { it >= limitPerPattern }) break
        }
        return result
    }
}
