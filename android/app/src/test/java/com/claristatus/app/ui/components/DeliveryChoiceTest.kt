package com.claristatus.app.ui.components

import org.junit.Assert.*
import org.junit.Test

class DeliveryChoiceTest {
    @Test fun firstRunAndRecentLimit() {
        var d = DeliveryChoice("owner")
        assertFalse(d.direct)
        for (i in 1..7) d = d.choose("n123456$i")
        assertTrue(d.direct)
        assertEquals(5,d.recent.size)
        val again = d.choose("n1234565")
        assertEquals("n1234565",again.selected)
        assertEquals(5,again.recent.distinct().size)
        assertEquals(again.selected,again.recent.first())
        val removed = again.forget(again.selected)
        assertTrue(removed.selected.isEmpty())
        assertFalse(again.selected in removed.recent)
        assertFalse(removed.copy(direct=false).direct)
    }

    @Test fun noNameMatchingOrStaleHandles() {
        val owner = "1".repeat(64)
        val token = "2".repeat(64)
        val handle = "c"+"a".repeat(16)
        val d = parseDirectory("$owner\n$token\t$handle\t0123\tTest")!!
        assertEquals(handle,d.resolve(token)?.handle)
        assertNull(d.resolve("Test"))
        assertNull(d.resolve(handle))
        assertNull(parseDirectory(owner)!!.resolve(token))
        assertNull(parseDirectory("error: disconnected"))
        assertEquals("Phone · •••• 4567",d.resolve("n1234567")?.label)
        assertNull(d.resolve("n12"))
    }

    @Test fun captionAndReviewLabels() {
        assertEquals("Hello",captionForPart(" Hello ",0))
        assertEquals("",captionForPart("Hello",1))
        assertTrue(videoSummary(Triple(1152,1920,500L),1000000L).startsWith("FHD"))
        assertTrue(videoSummary(Triple(1280,768,500L),1000000L).startsWith("HD"))
        assertFalse(videoSummary(null,0).contains("HD"))
    }

    @Test fun statusRequiresConfirmedAllowList() {
        assertEquals(2,confirmedAudience(true,false,"allow_list","2"))
        assertNull(confirmedAudience(false,false,"allow_list","2"))
        assertNull(confirmedAudience(true,true,"allow_list","2"))
        assertNull(confirmedAudience(true,false,"deny_list","2"))
        assertNull(confirmedAudience(true,false,"allow_list","0"))
        assertNull(confirmedAudience(true,false,"allow_list","?"))
    }

    @Test fun retrySkipsConfirmedAndRespectsSinglePart() {
        assertEquals(listOf(0,2),pendingParts(3,setOf(1),null))
        assertEquals(listOf(2),pendingParts(3,setOf(1),2))
        assertTrue(pendingParts(3,setOf(1),1).isEmpty())
        assertTrue(pendingParts(3,emptySet(),3).isEmpty())
    }
}
