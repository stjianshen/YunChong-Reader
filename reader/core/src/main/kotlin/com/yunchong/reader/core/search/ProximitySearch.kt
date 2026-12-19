package com.yunchong.reader.core.search

data class SearchOptions(
    /** 邻近窗口：所有关键字须落在长度 ≤ window 的区间内（单关键字时忽略）。 */
    val window: Int = 30,
    val maxHits: Int = 10_000,
    val maxOccurrencesPerTerm: Int = 50_000,
    val caseInsensitive: Boolean = true,
    val widthInsensitive: Boolean = true
)

/** 一次命中：`[start, end)`，start 为最早关键字的起点，end 为最晚关键字的终点。 */
data class SearchHit(val start: Int, val end: Int)

/**
 * 多关键字「邻近合取」搜索（docs/DESIGN.md §10.2 / §10.3）。
 *
 * 算法：Aho-Corasick 一次扫出所有出现点，再以每个出现点为**窗口起点**做锚定判定——
 * 对每个关键字取「起点 ≥ 锚点」的第一次出现，要求其终点 ≤ 锚点 + window。
 * 由于同一关键字每次出现长度相同，这条首次出现就是窗口内最优解，因此判定是精确的。
 *
 * 复杂度约 `O(n + m·k·log m)`（n 文本长度、m 命中数、k 关键字个数），远小于逐词扫描。
 */
object ProximitySearch {

    fun search(
        text: String,
        terms: List<String>,
        options: SearchOptions = SearchOptions(),
        /** 禁止跨越的边界偏移（通常是章节起始），命中区间跨界则丢弃。 */
        boundaries: IntArray = IntArray(0)
    ): List<SearchHit> {
        if (text.isEmpty()) return emptyList()

        val needNormalize = options.caseInsensitive || options.widthInsensitive
        val haystack = if (needNormalize) SearchNormalizer.normalize(text) else text

        val normalizedTerms = terms.asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { if (needNormalize) SearchNormalizer.normalize(it) else it }
            .filter { it.isNotEmpty() }
            .distinct()
            .toList()

        if (normalizedTerms.isEmpty()) return emptyList()

        val occurrences = AhoCorasick(normalizedTerms).findAll(haystack, options.maxOccurrencesPerTerm)
        if (occurrences.isEmpty()) return emptyList()

        if (normalizedTerms.size == 1) {
            return occurrences.asSequence()
                .map { SearchHit(it.start, it.end) }
                .distinctBy { it.start }
                .filter { !crossesBoundary(boundaries, it.start, it.end) }
                .take(options.maxHits)
                .toList()
        }

        val perTerm = Array(normalizedTerms.size) { ArrayList<Occurrence>() }
        for (o in occurrences) perTerm[o.pattern].add(o)
        if (perTerm.any { it.isEmpty() }) return emptyList()

        val window = options.window.coerceAtLeast(1)
        val events = occurrences.sortedBy { it.start }
        val hits = ArrayList<SearchHit>()
        var lastStart = -1

        for (event in events) {
            if (event.start == lastStart) continue

            var spanEnd = -1
            var ok = true
            for (term in perTerm.indices) {
                val list = perTerm[term]
                val index = lowerBoundByStart(list, event.start)
                if (index >= list.size) {
                    ok = false
                    break
                }
                val occurrence = list[index]
                if (occurrence.end - event.start > window) {
                    ok = false
                    break
                }
                if (occurrence.end > spanEnd) spanEnd = occurrence.end
            }
            if (!ok || spanEnd < 0) continue
            if (crossesBoundary(boundaries, event.start, spanEnd)) continue

            hits.add(SearchHit(event.start, spanEnd))
            lastStart = event.start
            if (hits.size >= options.maxHits) break
        }

        return hits
    }

    private fun lowerBoundByStart(list: List<Occurrence>, start: Int): Int {
        var lo = 0
        var hi = list.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (list[mid].start < start) lo = mid + 1 else hi = mid
        }
        return lo
    }

    private fun crossesBoundary(boundaries: IntArray, start: Int, end: Int): Boolean {
        if (boundaries.isEmpty()) return false
        val index = lowerBound(boundaries, start + 1)
        return index < boundaries.size && boundaries[index] <= end
    }

    private fun lowerBound(arr: IntArray, value: Int): Int {
        var lo = 0
        var hi = arr.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (arr[mid] < value) lo = mid + 1 else hi = mid
        }
        return lo
    }
}
