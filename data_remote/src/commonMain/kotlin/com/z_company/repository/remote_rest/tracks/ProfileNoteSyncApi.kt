package com.z_company.repository.remote_rest.tracks

import com.z_company.repository.remote_rest.RemoteRestClient
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlinx.serialization.Serializable

@Serializable
data class ProfileNoteSyncBody(
    val text: String,
    val axisKm: Double,
    val railKm: Double? = null,
    val axisHash: String? = null,
    val sectionVersion: Int? = null,
    val segmentName: String? = null,
)

@Serializable
data class ProfileNoteSyncOperation(val id: String, val note: ProfileNoteSyncBody? = null) {
    fun encode(): String = RemoteRestClient.appJson.encodeToString(serializer(), this)
    companion object {
        fun decode(raw: String): ProfileNoteSyncOperation = RemoteRestClient.appJson.decodeFromString(serializer(), raw)
    }
}

@Serializable
data class ProfileNoteSyncSnapshot(val revision: Long, val operations: List<ProfileNoteSyncOperation>)

class ProfileNoteSyncApi(private val client: HttpClient) {
    @Serializable private data class Batch(val operations: List<ProfileNoteSyncOperation>)

    suspend fun exchange(section: String, token: String, operations: List<ProfileNoteSyncOperation>): ProfileNoteSyncSnapshot =
        client.post("v1/profile-notes/$section/sync") {
            bearerAuth(token)
            contentType(ContentType.Application.Json)
            setBody(Batch(operations))
        }.body()
}
