package jp.sellira.sellerlens.models

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * GET /api/graph-data の応答(Pro 限定)。各要素は [unix 秒, 値]。値 -1 は「データなし」。
 */
@Serializable
data class GraphData(
    val series: Series,
    /** 無料枠ユニットの残量。非 Pro に付く。 */
    val quota: QuotaInfo? = null,
    /** Keepa スロットルのデバッグ情報。サーバー側キー名は "_keepaDebug"。 */
    @SerialName("_keepaDebug") val keepaDebug: KeepaDebugInfo? = null,
) {
    @Serializable
    data class Series(
        val amazon: List<List<Double>>,
        val new: List<List<Double>>,
        val used: List<List<Double>>,
        val rank: List<List<Double>>,
        // 旧サーバー(キーが無い)でも読めるよう空リストを既定にする。
        val newCount: List<List<Double>> = emptyList(),
        val usedCount: List<List<Double>> = emptyList(),
        val collectibleCount: List<List<Double>> = emptyList(),
    )
}
