package jp.sellira.sellerlens.models

import kotlinx.serialization.Serializable

/** GET /api/notice が返す告知1件。id は既読管理に使うため必須。url と level は省略され得る。 */
@Serializable
data class ServerNotice(
    val id: String,
    val title: String,
    val body: String,
    val url: String? = null,
    val level: String? = null,
)

/** GET /api/notice の応答全体。notice が null なら表示すべき告知は無い。 */
@Serializable
data class NoticeResponse(
    val notice: ServerNotice? = null,
)
