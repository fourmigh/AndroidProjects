package org.caojun.series

/** 一个系列（合集）。 */
data class Series(
    val tmdbId: Int,
    val name: String,
    val movies: List<SeriesMovie>,
)

/** 系列里的一部电影。 */
data class SeriesMovie(
    val tmdbId: Int,
    val title: String,
    val originalTitle: String,
    val year: String,
)
