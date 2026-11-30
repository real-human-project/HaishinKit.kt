package com.haishinkit.rtmp

import android.net.Uri

internal class RtmpUri(
    private val uri: Uri,
) {
    val streamName: String
        get() {
            val query = if (uri.getQueryParameter("leg") != null) "?${uri.encodedQuery}" else ""
            return uri.pathSegments.last().toString() + query
        }

    val tcUrl: String
        get() {
            val path = uri.pathSegments.first().toString()
            val tcUrl = uri.buildUpon().path(path)
            if (uri.getQueryParameter("leg") != null) tcUrl.clearQuery()
            return tcUrl.toString()
        }

    override fun toString() = uri.toString()
}
