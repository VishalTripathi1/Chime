package com.messaging.data.repository

import retrofit2.Response

/** Return a complete snapshot, or the failed response; never prune against a partial page. */
internal suspend fun <T> fetchAllPages(fetch: suspend (Int) -> Response<List<T>>): Response<List<T>> {
    val rows = mutableListOf<T>()
    var page = 0
    while (true) {
        val response = fetch(page++)
        if (!response.isSuccessful || response.body() == null) return response
        val batch = response.body()!!
        rows.addAll(batch)
        if (batch.size < 100) return Response.success(rows)
    }
}
