@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package com.z_company.iosapp.viewmodel

import com.z_company.iosapp.session.AuthSessionHolder
import com.z_company.domain.track.EdgeTraversal
import com.z_company.domain.track.GraphEdge
import com.z_company.domain.track.IosProfileLeg
import com.z_company.repository.remote_rest.tracks.AdvisorGraphPathDto
import com.z_company.domain.track.SectionSummary
import com.z_company.repository.remote_rest.RemoteRestClient
import com.z_company.repository.remote_rest.tracks.AdvisorSectionSummaryDto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import platform.Foundation.NSHTTPURLResponse
import platform.Foundation.NSMutableURLRequest
import platform.Foundation.NSString
import platform.Foundation.NSURL
import platform.Foundation.NSURLComponents
import platform.Foundation.NSURLQueryItem
import platform.Foundation.NSURLRequest
import platform.Foundation.NSURLSession
import platform.Foundation.NSURLSessionConfiguration
import platform.Foundation.NSURLSessionTask
import platform.Foundation.NSURLSessionTaskDelegateProtocol
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.create
import platform.Foundation.dataTaskWithRequest
import platform.Foundation.setHTTPMethod
import platform.Foundation.setValue
import platform.darwin.NSObject
import kotlin.coroutines.resume

data class IosAdvisorSectionSummary(
    val id: String,
    val name: String,
    val fromStation: String,
    val toStation: String,
    val lengthKm: Double,
    val version: Int,
    val matchSummary: SectionSummary,
)

data class IosAdvisorCatalogResult(
    val status: String,
    val sections: List<IosAdvisorSectionSummary> = emptyList(),
)

/** Reads the documented bearer-only catalog. It cannot fetch protected section profiles. */
class IosAdvisorCatalogSource(private val authSession: AuthSessionHolder) {
    private data class Session(val token: String, val userId: String?)

    private class NoRedirects : NSObject(), NSURLSessionTaskDelegateProtocol {
        override fun URLSession(
            session: NSURLSession,
            task: NSURLSessionTask,
            willPerformHTTPRedirection: NSHTTPURLResponse,
            newRequest: NSURLRequest,
            completionHandler: (NSURLRequest?) -> Unit,
        ) = completionHandler(null)
    }

    private val session = NSURLSession.sessionWithConfiguration(
        NSURLSessionConfiguration.ephemeralSessionConfiguration,
        delegate = NoRedirects(),
        delegateQueue = null,
    )

    @Throws(Exception::class)
    suspend fun load(): IosAdvisorCatalogResult {
        val startingSession = identity() ?: return IosAdvisorCatalogResult("login_required")
        val startingBase = RemoteRestClient.BASE_URL
        val result = try {
            fetch(startingBase, startingSession.token)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            IosAdvisorCatalogResult("unavailable")
        }
        val current = identity()
        return when {
            current == null -> IosAdvisorCatalogResult("login_required")
            current != startingSession || startingBase != RemoteRestClient.BASE_URL -> IosAdvisorCatalogResult("unavailable")
            else -> result
        }
    }

    private suspend fun identity(): Session? {
        val token = authSession.currentToken()?.takeIf(String::isNotBlank) ?: return null
        val userId = authSession.currentUserId()?.takeIf(String::isNotBlank)
        return if (authSession.currentToken() == token) Session(token, userId) else null
    }

    /** Same public graph metadata as Android; owner details still require protected delivery. */
    @Throws(Exception::class)
    suspend fun graphPath(from: String, to: String): List<EdgeTraversal>? {
        if (from.isBlank() || to.isBlank() || from.length > 200 || to.length > 200) return null
        val startingSession = identity() ?: return null
        val base = RemoteRestClient.BASE_URL
        val path = base.trimEnd('/') + "/v1/advisor/graph/path"
        val components = NSURLComponents.componentsWithString(path) ?: return null
        components.queryItems = listOf(
            NSURLQueryItem.queryItemWithName("from_station", from),
            NSURLQueryItem.queryItemWithName("to_station", to),
        )
        val url = components.URL ?: return null
        val result = try {
            val (status, json) = request(url, startingSession.token)
            if (status != 200 || json == null) return null
            val dto = RemoteRestClient.appJson.decodeFromString<AdvisorGraphPathDto>(json)
            if (dto.version.isBlank() || dto.traversals.size !in 2..192) return null
            dto.traversals.map {
                val e = it.edge
                EdgeTraversal(GraphEdge(e.id, e.sectionId.lowercase(), e.fromKm, e.toKm,
                    e.fromNode, e.toNode, e.lengthKm), it.startKm, it.endKm)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return null
        }
        return result.takeIf { identity() == startingSession && base == RemoteRestClient.BASE_URL }
    }

    private suspend fun fetch(base: String, token: String): IosAdvisorCatalogResult {
        val url = NSURL.URLWithString(base.trimEnd('/') + "/v1/advisor/sections")
            ?: return IosAdvisorCatalogResult("unavailable")
        val (status, json) = request(url, token)
        return when {
            status == 401 -> IosAdvisorCatalogResult("login_required")
            status != 200 || json == null -> IosAdvisorCatalogResult("unavailable")
            else -> IosAdvisorCatalogResult(
                "ready",
                RemoteRestClient.appJson.decodeFromString<List<AdvisorSectionSummaryDto>>(json)
                    .asSequence()
                    .filter { it.id.isNotBlank() && it.lengthKm.isFinite() && it.lengthKm >= 0.0 }
                    .distinctBy { it.id }
                    .map {
                        IosAdvisorSectionSummary(
                            it.id, it.name, it.fromStation, it.toStation, it.lengthKm, it.version,
                            IosProfileLeg.summary(it.id, it.name, it.fromStation, it.toStation, it.lengthKm,
                                it.elementsCount, it.updatedAt, it.bbox),
                        )
                    }
                    .toList(),
            )
        }
    }

    private suspend fun request(url: NSURL, token: String): Pair<Int?, String?> {
        if (!url.scheme.equals("https", ignoreCase = true) || url.host.isNullOrBlank()) return null to null
        val request = NSMutableURLRequest(url)
        request.setHTTPMethod("GET")
        request.setTimeoutInterval(25.0)
        request.setValue("Bearer $token", forHTTPHeaderField = "Authorization")
        request.setValue("application/json", forHTTPHeaderField = "Accept")
        return suspendCancellableCoroutine { continuation ->
            val task = session.dataTaskWithRequest(request) { data, response, error ->
                val code = if (error == null) (response as? NSHTTPURLResponse)?.statusCode?.toInt() else null
                val body = if (code == 200 && data != null && data.length <= 2_097_152uL) {
                    NSString.create(data = data, encoding = NSUTF8StringEncoding)?.toString()
                } else null
                continuation.resume(code to body)
            }
            continuation.invokeOnCancellation { task.cancel() }
            task.resume()
        }
    }
}
