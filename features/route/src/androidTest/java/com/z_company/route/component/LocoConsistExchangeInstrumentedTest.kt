package com.z_company.route.component

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.z_company.domain.loco.LocoConsist
import com.z_company.repository.remote_rest.RemoteRestClient
import java.util.UUID
import java.io.IOException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LocoConsistExchangeInstrumentedTest {
    @Test fun isolatedClientsLinkConflictUnlinkAndReopen() = runBlocking {
        val registry = InstrumentationRegistry.getInstrumentation()
        val base = InstrumentationRegistry.getArguments().getString("consistTestUrl")
        org.junit.Assume.assumeTrue("Run only with an isolated local consist server", base == "http://127.0.0.1:18765/")
        val context = registry.targetContext
        val prefix = "test_loco_consist_" + UUID.randomUUID().toString()
        val left = LocoLinkStore(context, prefix + "_a")
        val right = LocoLinkStore(context, prefix + "_b")
        val account = "00000000-0000-4000-8000-000000000001"
        val route = "00000000-0000-4000-8000-000000000100"
        val a = "00000000-0000-4000-8000-000000000101"
        val b = "00000000-0000-4000-8000-000000000102"
        val c = "00000000-0000-4000-8000-000000000103"
        val ab = LocoConsist.linkKey(a, b)
        val bc = LocoConsist.linkKey(b, c)
        val savedBase = RemoteRestClient.BASE_URL
        RemoteRestClient.useBaseUrl(base!!)
        try {
            withTimeout(30_000L) {
                val exchange: suspend (LocoLinkStore) -> Boolean = { store ->
                    store.exchangeCached(account, route) { version, changes ->
                        RemoteRestClient.locoConsistSyncApi.exchange(route, "consist-e2e-owner", version, changes)
                    }
                }
                exchange(left)
                exchange(right)
                assertEquals(emptySet<String>(), left.links(route, account))
                left.toggle(route, a, b, account)
                try {
                    left.exchangeCached(account, route) { _, _ -> throw IOException("offline fixture") }
                    fail("Fixture must simulate an offline request")
                } catch (_: IOException) {
                    assertEquals(setOf(ab), LocoLinkStore(context, prefix + "_a").links(route, account))
                }
                exchange(left)
                exchange(right)
                assertEquals(setOf(ab), right.links(route, account))
                left.toggle(route, a, b, account)
                right.toggle(route, b, c, account)
                exchange(right)
                assertTrue("An edit based on an older revision remains queued", exchange(left))
                exchange(left)
                exchange(right)
                assertEquals(setOf(bc), left.links(route, account))
                assertEquals(setOf(bc), right.links(route, account))
                val reopened = LocoLinkStore(context, prefix + "_b")
                assertEquals(setOf(bc), reopened.links(route, account))
                reopened.toggle(route, c, b, account)
                exchange(reopened)
                exchange(left)
                assertEquals(emptySet<String>(), left.links(route, account))
                assertEquals(emptySet<String>(), reopened.links(route, account))
            }
        } finally {
            RemoteRestClient.useBaseUrl(savedBase)
            context.deleteSharedPreferences(prefix + "_a")
            context.deleteSharedPreferences(prefix + "_b")
        }
    }
}
