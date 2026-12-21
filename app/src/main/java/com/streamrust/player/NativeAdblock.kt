package com.streamrust.player

object NativeAdblock {
    init { System.loadLibrary("streamrust") }
    external fun init(rules: String): Boolean
    external fun shouldBlock(
        url: String,
        sourceUrl: String,
        accept: String,
        isMainFrame: Boolean,
        isSubframe: Boolean
    ): Boolean
}
