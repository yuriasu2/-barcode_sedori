package jp.sellira.sellerlens.store

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

private val LOCAL_DEBUG_HOSTS = setOf("10.0.2.2", "localhost", "127.0.0.1")

/**
 * 自動操作(debugSearchCode)で検索を送ってよいサーバーか。http/https で、ホストが
 * エミュレータから見た開発機(10.0.2.2)・localhost・127.0.0.1 のときだけ true。
 * 解析できない文字列は false。大文字小文字・末尾の `/`・パス・ポートには左右されない。
 */
internal fun isLocalDebugServer(serverUrl: String): Boolean =
    serverUrl.toHttpUrlOrNull()?.host in LOCAL_DEBUG_HOSTS
