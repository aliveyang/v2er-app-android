package me.ghui.v2er.v4.core.forum

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * 统一分页游标，屏蔽页码分页、不透明游标与 Discourse 楼层切片的协议差异。
 */
@Serializable
sealed interface PageCursor {
    @Serializable
    @SerialName("initial")
    data object Initial : PageCursor

    @Serializable
    @SerialName("page")
    data class PageNumber(val page: Int) : PageCursor {
        init {
            require(page >= 1) { "page must be >= 1, was $page" }
        }
    }

    @Serializable
    @SerialName("token")
    data class Token(val value: String) : PageCursor {
        init {
            require(value.isNotBlank()) { "cursor token must not be blank" }
        }
    }

    @Serializable
    @SerialName("post_ids")
    data class PostIds(val ids: List<String>) : PageCursor {
        init {
            require(ids.isNotEmpty()) { "post ids must not be empty" }
        }
    }
}

/**
 * 通用分页结果包装。
 */
@Serializable
data class PagedResult<T>(
    val items: List<T>,
    val nextCursor: PageCursor? = null,
    val totalCount: Int? = null,
) {
    val hasMore: Boolean
        get() = nextCursor != null
}
