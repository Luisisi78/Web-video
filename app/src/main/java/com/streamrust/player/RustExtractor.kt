package com.streamrust.player

object RustExtractor {
    init { System.loadLibrary("streamrust") }
    external fun extractCandidates(pageUrl: String): String
}
