package com.z_company.route.util

import android.content.ContextWrapper
import android.content.Intent
import android.text.SpannableString
import android.text.style.URLSpan
import android.text.util.Linkify
import android.view.View
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.z_company.domain.entities.route.Route
import com.z_company.repository.remote_rest.ShareRouteManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ShareLinkClickableTest {
    @Test fun androidRecognizesAndOpensSingleRoute() = assertClickable(listOf("fixture-a"))

    @Test fun androidRecognizesAndOpensTheWholeGroupUrl() =
        assertClickable(listOf("fixture-a", "fixture-b", "fixture-c"))

    @Suppress("DEPRECATION")
    private fun assertClickable(ids: List<String>) {
        val data = ShareLinkData.fromRoutes(ids.map { Route() to ShareRouteManager.buildShareUrl(it) })
        val chooser = data.toShareIntent()
        val send = requireNotNull(chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT))
        assertEquals("text/plain", send.type)
        val body = SpannableString(requireNotNull(send.getStringExtra(Intent.EXTRA_TEXT)))
        assertTrue(Linkify.addLinks(body, Linkify.WEB_URLS))
        val span = body.getSpans(0, body.length, URLSpan::class.java).single()
        assertEquals(data.text.lineSequence().last(), span.url)
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        var opened: Intent? = null
        instrumentation.runOnMainSync {
            val recordingContext = object : ContextWrapper(instrumentation.targetContext) {
                override fun startActivity(intent: Intent) { opened = intent }
            }
            span.onClick(View(recordingContext))
        }
        assertEquals(Intent.ACTION_VIEW, opened?.action)
        assertEquals(ids, ShareRouteManager.parseShareIds(opened?.dataString.orEmpty()))
    }
}
