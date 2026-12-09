package com.lumeniptv.app

import com.lumeniptv.app.data.M3uParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class M3uParserTest {

    @Test
    fun parsesExtinfWithCommasAndVlcOptions() {
        val sample = "\uFEFF#EXTM3U\r\n" +
            "#EXTINF:-1 tvg-id=\"la1\" tvg-name=\"La 1, HD\" tvg-logo=\"https://example.com/la1.png\" group-title=\"Generalistas\",La 1 HD\r\n" +
            "#EXTVLCOPT:http-user-agent=CustomUA/2.0\r\n" +
            "#EXTVLCOPT:http-referrer=https://rtve.es/\r\n" +
            "https://rtvelivestream.rtve.es/rtvesec/la1/la1_main_dvr.m3u8\r\n" +
            "#EXTINF:-1,Deportes 24\r\n" +
            "#EXTGRP:Deportes\r\n" +
            "https://example.com/sports.m3u8\r\n"

        val channels = M3uParser.parse(sample)
        assertEquals(2, channels.size)
        assertEquals("La 1 HD", channels[0].name)
        assertEquals("Generalistas", channels[0].group)
        assertEquals("CustomUA/2.0", channels[0].userAgent)
        assertEquals("https://rtve.es/", channels[0].referrer)
        assertEquals("https://example.com/la1.png", channels[0].logo)

        assertEquals("Deportes 24", channels[1].name)
        assertEquals("Deportes", channels[1].group)
    }

    @Test
    fun parsesDemoSamplePlaylist() {
        val channels = M3uParser.parse(M3uParser.demoSampleM3u())
        assertTrue(channels.size >= 5)
    }
}
