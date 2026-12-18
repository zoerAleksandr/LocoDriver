package com.z_company.route.component

import android.content.Context
import android.util.Base64
import com.z_company.domain.loco.LocoConsist
import com.z_company.repository.SecureTokenStorage
import com.z_company.repository.remote_rest.LocoConsistChange
import com.z_company.repository.remote_rest.RemoteRestClient
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

/** Device cache + durable queue. Server state is scoped to the signed-in account and route. */
internal class LocoLinkStore(context: Context, prefsName: String = "route_loco_consists") {
    private val prefs = context.applicationContext.getSharedPreferences(prefsName, Context.MODE_PRIVATE)

    private data class Pending(val linked: Boolean, val id: String = UUID.randomUUID().toString())
    private data class State(val version: Long, val server: Set<String>, val pending: Map<String, Pending>) {
        fun effective(): Set<String> = (server + pending.filterValues { it.linked }.keys) -
            pending.filterValues { !it.linked }.keys
    }

    private fun read(key: String): State {
        val raw = prefs.getString(key, null) ?: return State(0, emptySet(), emptyMap())
        val obj = JSONObject(raw)
        val links = obj.getJSONArray("links")
        val pending = obj.getJSONObject("pending")
        return State(obj.getLong("version"), (0 until links.length()).mapTo(mutableSetOf()) { links.getString(it) },
            pending.keys().asSequence().associateWith {
                val entry = pending.getJSONObject(it)
                Pending(entry.getBoolean("linked"), entry.getString("id"))
            })
    }

    private fun updateState(key: String, state: State, forget: String? = null) {
        val pending = JSONObject()
        state.pending.forEach { (k, v) ->
            pending.put(k, JSONObject().put("linked", v.linked).put("id", v.id))
        }
        val editor = prefs.edit().putString(key, JSONObject().put("version", state.version)
            .put("links", org.json.JSONArray(state.server.toList())).put("pending", pending).toString())
        if (forget != null) editor.remove(forget)
        editor.apply()
    }

    private fun scope(account: String, route: String) = "account:$account:route:$route"
    private fun guest(route: String) = "route:$route"

    fun links(routeId: String, account: String?): Set<String> = synchronized(lock) {
        if (account == null) prefs.getStringSet(guest(routeId), null).orEmpty().toSet()
        else {
            val state = read(scope(account, routeId))
            (state.effective() + prefs.getStringSet(guest(routeId), null).orEmpty()) -
                state.pending.filterValues { !it.linked }.keys
        }
    }

    fun toggle(routeId: String, firstId: String, secondId: String, account: String?): Boolean? {
        if (routeId.isBlank() || firstId.isBlank() || secondId.isBlank() || firstId == secondId) return null
        val link = LocoConsist.linkKey(firstId, secondId)
        return synchronized(lock) {
            val old = links(routeId, account)
            val linked = link !in old
            if (account == null) {
                val next = if (linked) old + link else old - link
                prefs.edit().putStringSet(guest(routeId), next).apply()
            } else {
                val key = scope(account, routeId)
                val current = read(key)
                // A local draft stays intact until the server confirms the route's owner.
                updateState(key, current.copy(pending = current.pending + (link to Pending(linked))))
            }
            revision.update { it + 1 }
            edits.update { it + 1 }
            linked
        }
    }

    fun removeMember(routeId: String, locoId: String, account: String?) {
        if (routeId.isBlank() || locoId.isBlank()) return
        fun containsMember(link: String) = link.split('|').any { it == locoId }
        synchronized(lock) {
            val guestKey = guest(routeId)
            val draft = prefs.getStringSet(guestKey, null).orEmpty().toSet()
            val draftPairs = draft.filter(::containsMember)
            var changed = draftPairs.isNotEmpty()
            if (changed) prefs.edit().putStringSet(guestKey, draft - draftPairs.toSet()).apply()
            if (account != null) {
                val key = scope(account, routeId)
                val state = read(key)
                val removed = (state.server + state.pending.keys).filter(::containsMember)
                if (removed.isNotEmpty()) {
                    updateState(key, state.copy(pending = state.pending + removed.associateWith { Pending(false) }))
                    changed = true
                }
            }
            if (changed) {
                revision.update { it + 1 }
                edits.update { it + 1 }
            }
        }
    }

    suspend fun watch(tokens: SecureTokenStorage, routeId: String) {
        if (!isUuid(routeId)) return
        tokens.getUserIdFlow().collectLatest { account ->
            if (account.isNullOrBlank()) return@collectLatest
            withContext(Dispatchers.IO) {
                while (true) {
                    val before = edits.value
                    val retry = try {
                        exchange(tokens, account, routeId)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        false // No network/route yet; cached choices and unsent edits stay intact.
                    }
                    withTimeoutOrNull(if (retry) 1_000 else 30_000) { edits.first { it != before } }
                }
            }
        }
    }

    private suspend fun exchange(tokens: SecureTokenStorage, account: String, routeId: String): Boolean {
        val token = tokens.getAuthBearerTokenFlow().first() ?: return false
        if (tokenOwner(token) != account.lowercase()) return false
        return exchangeCached(account, routeId, { tokens.getUserIdFlow().first() == account }) { version, changes ->
            RemoteRestClient.locoConsistSyncApi.exchange(routeId, token, version, changes)
        }
    }

    /** One request/merge against the signed-in route; separate from session acquisition. */
    internal suspend fun exchangeCached(
        account: String,
        routeId: String,
        accountStillCurrent: suspend () -> Boolean = { true },
        request: suspend (Long, List<LocoConsistChange>) -> com.z_company.repository.remote_rest.LocoConsistSnapshot,
    ): Boolean = network.withLock {
            if (!accountStillCurrent()) return@withLock false
            val key = scope(account, routeId)
            val sent = synchronized(lock) { read(key) }
            val operations = sent.pending.entries.mapNotNull { (link, change) ->
                val pair = link.split('|')
                if (pair.size != 2 || !pair.all(::isUuid)) null
                else LocoConsistChange(pair[0], pair[1], change.linked)
            }
            val snapshot = request(sent.version, operations)
            if (!accountStillCurrent()) return@withLock false
            currentCoroutineContext().ensureActive()
            synchronized(lock) {
                val current = read(key)
                val suffix = guest(routeId)
                val imported = prefs.getStringSet(suffix, null).orEmpty().filter { link ->
                    val p = link.split('|')
                    p.size == 2 && p.all(::isUuid)
                }.associateWith { Pending(true) }
                val deferred = snapshot.deferred.filter { it.size == 2 }.mapTo(mutableSetOf()) {
                    LocoConsist.linkKey(it[0], it[1])
                }
                val accepted = if (snapshot.applied) sent.pending.filterKeys { it !in deferred } else emptyMap()
                val remainder = current.pending.filter { (k, v) -> accepted[k]?.id != v.id }
                val received = snapshot.links.filter { it.size == 2 }.mapTo(mutableSetOf()) {
                    LocoConsist.linkKey(it[0], it[1])
                }
                val pending = imported.filterKeys { it !in current.pending } + remainder
                val next = State(snapshot.revision, received, pending)
                val before = links(routeId, account)
                if (next != current || prefs.contains(suffix)) updateState(key, next, suffix)
                if (before != next.effective()) revision.update { it + 1 }
                pending.keys.any { it !in deferred }
            }
        }

    companion object {
        private val lock = Any()
        private val network = Mutex()
        private val edits = MutableStateFlow(0)
        val revision = MutableStateFlow(0)

        private fun isUuid(value: String): Boolean =
            runCatching { UUID.fromString(value).toString().equals(value, true) }.getOrDefault(false)

        private fun tokenOwner(token: String): String? = runCatching {
            val payload = token.split('.').takeIf { it.size == 3 }?.get(1) ?: return null
            val claims = JSONObject(String(Base64.decode(payload, Base64.URL_SAFE or Base64.NO_WRAP)))
            UUID.fromString(claims.getString("sub")).toString()
        }.getOrNull()
    }
}
