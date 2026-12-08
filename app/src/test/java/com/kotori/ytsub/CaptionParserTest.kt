package com.kotori.ytsub

import org.junit.Assert.assertEquals
import org.junit.Test

class CaptionParserTest {

    @Test
    fun manualJson3_joinsSegsAndRemovesOverlap() {
        val body = """{"events":[
            {"tStartMs":0,"dDurationMs":2000,"segs":[{"utf8":"Hello\nworld"}]},
            {"tStartMs":1500,"dDurationMs":2000,"segs":[{"utf8":"second"}]},
            {"tStartMs":4000,"dDurationMs":1000,"segs":[{"utf8":"\n"}]}]}"""
        assertEquals(
            listOf(Cue(0, 1500, "Hello world"), Cue(1500, 3500, "second")),
            CaptionParser.parse(body, asr = false),
        )
    }

    @Test
    fun asrJson3_groupsWordsIntoSentences() {
        val body = """{"events":[
            {"tStartMs":0,"dDurationMs":5000,"wWinId":1,"segs":[{"utf8":"so"},{"utf8":" today","tOffsetMs":300},{"utf8":" we","tOffsetMs":600},{"utf8":" talk.","tOffsetMs":900}]},
            {"tStartMs":1200,"dDurationMs":10,"aAppend":1,"wWinId":1,"segs":[{"utf8":"\n"}]},
            {"tStartMs":1300,"dDurationMs":4000,"wWinId":1,"segs":[{"utf8":"next"},{"utf8":" part","tOffsetMs":200}]},
            {"tStartMs":4000,"dDurationMs":2000,"wWinId":1,"segs":[{"utf8":"after"},{"utf8":" pause","tOffsetMs":300}]}]}"""
        assertEquals(
            listOf(Cue(0, 1300, "so today we talk."), Cue(1300, 2400, "next part"), Cue(4000, 5200, "after pause")),
            CaptionParser.parse(body, asr = true),
        )
    }

    @Test
    fun asrJson3_cjkWordsJoinedWithoutSpaces() {
        val body = """{"events":[{"tStartMs":0,"dDurationMs":3000,"segs":[{"utf8":"こんにちは"},{"utf8":"世界","tOffsetMs":400}]}]}"""
        assertEquals("こんにちは世界", CaptionParser.parse(body, asr = true).single().source)
    }

    @Test
    fun srv3Xml() {
        val body = """<?xml version="1.0" encoding="utf-8" ?><timedtext format="3"><body>""" +
            """<p t="1000" d="2000">Hello &amp; welcome</p><p t="3000" d="1000">Bye</p></body></timedtext>"""
        assertEquals(
            listOf(Cue(1000, 3000, "Hello & welcome"), Cue(3000, 4000, "Bye")),
            CaptionParser.parse(body, asr = false),
        )
    }

    @Test
    fun legacyXml() {
        val body = """<transcript><text start="1.5" dur="2">It&amp;#39;s ok</text></transcript>"""
        assertEquals(listOf(Cue(1500, 3500, "It's ok")), CaptionParser.parse(body, asr = false))
    }

    @Test
    fun siteDetection() {
        val yt = BrowserActivity.Site.YOUTUBE
        val rd = BrowserActivity.Site.REDDIT
        assertEquals(yt, BrowserActivity.siteOf("https://m.youtube.com/watch?v=abc"))
        assertEquals(yt, BrowserActivity.siteOf("https://youtube.com/"))
        assertEquals(yt, BrowserActivity.siteOf("https://youtu.be/abc"))
        assertEquals(rd, BrowserActivity.siteOf("https://www.reddit.com/r/AskReddit/comments/x/y/"))
        assertEquals(rd, BrowserActivity.siteOf("https://old.reddit.com/"))
        assertEquals(rd, BrowserActivity.siteOf("https://redd.it/abc"))
        assertEquals(null, BrowserActivity.siteOf("https://accounts.google.com/v3/signin?continue=https://m.youtube.com/"))
        assertEquals(null, BrowserActivity.siteOf("https://evil-youtube.com/"))
        assertEquals(null, BrowserActivity.siteOf("https://notreddit.com/"))
        assertEquals(null, BrowserActivity.siteOf(null))
    }

    @Test
    fun chromeUserAgentDropsWebViewMarkers() {
        val wv = "Mozilla/5.0 (Linux; Android 16; sdk_gphone64_arm64 Build/BP22.250325.006; wv) " +
            "AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/133.0.6943.137 Mobile Safari/537.36"
        assertEquals(
            "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/133.0.0.0 Mobile Safari/537.36",
            BrowserActivity.chromeUserAgent(wv),
        )
    }
}
