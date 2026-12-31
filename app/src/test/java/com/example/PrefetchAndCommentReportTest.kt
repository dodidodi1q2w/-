package com.example

import androidx.work.NetworkType
import com.example.data.ArticleComment
import com.example.data.REPORT_DETAILS_MAX_LENGTH
import com.example.data.buildCommentReportDetails
import com.example.ui.components.prefetchConstraints
import com.example.ui.components.prefetchNetworkType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PrefetchAndCommentReportTest {

    @Test
    fun wifiOnlyToggle_mapsToWorkManagerNetworkType() {
        // Toggle ON: prefetch may run only on an unmetered (Wi-Fi) network.
        assertEquals(NetworkType.UNMETERED, prefetchNetworkType(wifiOnly = true))
        assertEquals(
            NetworkType.UNMETERED,
            prefetchConstraints(wifiOnly = true).requiredNetworkType,
        )
        // Toggle OFF: any connected network, including cellular.
        assertEquals(NetworkType.CONNECTED, prefetchNetworkType(wifiOnly = false))
        assertEquals(
            NetworkType.CONNECTED,
            prefetchConstraints(wifiOnly = false).requiredNetworkType,
        )
    }

    @Test
    fun commentReportDetails_identifiesCommentAndStaysWithinRulesCap() {
        val details = buildCommentReportDetails(
            ArticleComment(
                id = "comment_123",
                articleId = "article_9",
                authorUid = "author_uid_7",
                authorName = "קורא",
                text = "א".repeat(1000),
            ),
        )
        assertTrue(details.contains("commentId=comment_123"))
        assertTrue(details.contains("authorUid=author_uid_7"))
        assertTrue(details.length <= REPORT_DETAILS_MAX_LENGTH)
    }
}
