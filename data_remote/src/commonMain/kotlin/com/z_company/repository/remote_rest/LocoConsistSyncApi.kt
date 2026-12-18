package com.z_company.repository.remote_rest

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlinx.serialization.Serializable

@Serializable
data class LocoConsistChange(val a: String, val b: String, val linked: Boolean)

@Serializable
data class LocoConsistSnapshot(
    val revision: Long,
    val links: List<List<String>>,
    val applied: Boolean,
    val deferred: List<List<String>> = emptyList(),
)

class LocoConsistSyncApi(private val client: HttpClient) {
    @Serializable private data class Batch(val revision: Long, val changes: List<LocoConsistChange>)

    suspend fun exchange(routeId: String, token: String, revision: Long, changes: List<LocoConsistChange>): LocoConsistSnapshot =
        client.post("v1/loco-consists/$routeId/sync") {
            bearerAuth(token)
            contentType(ContentType.Application.Json)
            setBody(Batch(revision, changes))
        }.body()
}
