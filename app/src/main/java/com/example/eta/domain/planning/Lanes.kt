package com.example.eta.domain.planning

/**
 * Where a block stands across the width of the day (step 60): [index] of
 * [count] columns. Blocks that collide are drawn **beside** each other rather
 * than on top of one another, so both stay readable and both can be pressed.
 */
data class Lane(val index: Int, val count: Int)

/** One span to be laid out — an id and its minutes, end exclusive. */
data class LaneSpan(val id: String, val from: Int, val to: Int)

/**
 * The columns a day's blocks are drawn in.
 *
 * Spans that overlap, directly or through a chain, form a **cluster**; inside
 * one each span takes the leftmost column free at its start, and every span of
 * the cluster is drawn at the cluster's width. A span that touches nothing keeps
 * the whole width — the ordinary day is drawn exactly as before.
 *
 * Containers are what is passed (journeys and break included), because the
 * frame around a task is drawn too and would otherwise run under its neighbour.
 */
fun laneLayout(spans: List<LaneSpan>): Map<String, Lane> {
    val sorted = spans.filter { it.to > it.from }.sortedWith(compareBy({ it.from }, { -it.to }))
    val result = mutableMapOf<String, Lane>()
    var cluster = mutableListOf<Pair<LaneSpan, Int>>()
    var clusterEnd = Int.MIN_VALUE
    // Where each column of the current cluster is free again.
    var columnEnds = mutableListOf<Int>()

    fun close() {
        val count = columnEnds.size.coerceAtLeast(1)
        cluster.forEach { (span, column) -> result[span.id] = Lane(column, count) }
        cluster = mutableListOf()
        columnEnds = mutableListOf()
    }

    sorted.forEach { span ->
        if (cluster.isNotEmpty() && span.from >= clusterEnd) close()
        val free = columnEnds.indexOfFirst { it <= span.from }
        val column = if (free >= 0) free else columnEnds.size
        if (free >= 0) columnEnds[free] = span.to else columnEnds.add(span.to)
        cluster.add(span to column)
        clusterEnd = if (cluster.size == 1) span.to else maxOf(clusterEnd, span.to)
    }
    if (cluster.isNotEmpty()) close()
    spans.filter { it.to <= it.from }.forEach { result[it.id] = Lane(0, 1) }
    return result
}
