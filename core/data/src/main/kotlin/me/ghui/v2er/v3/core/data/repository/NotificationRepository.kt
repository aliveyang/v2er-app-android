package me.ghui.v2er.v3.core.data.repository

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import me.ghui.v2er.v3.core.model.NotificationPage
import me.ghui.v2er.v3.core.network.v2ex.V2exHtmlService
import me.ghui.v2er.v3.core.network.v2ex.V2exJsonService
import javax.inject.Inject
import javax.inject.Singleton

interface NotificationRepository {
    val unreadCount: StateFlow<Int>

    fun updateUnreadCount(count: Int)
    suspend fun getNotifications(page: Int = 1): NotificationPage
}

@Singleton
class DefaultNotificationRepository @Inject constructor(
    private val htmlService: V2exHtmlService,
    private val jsonService: V2exJsonService,
) : NotificationRepository {

    private val _unreadCount = MutableStateFlow(0)
    override val unreadCount: StateFlow<Int> = _unreadCount.asStateFlow()

    override fun updateUnreadCount(count: Int) {
        _unreadCount.value = count.coerceAtLeast(0)
    }

    override suspend fun getNotifications(page: Int): NotificationPage {
        val safePage = page.coerceAtLeast(1)
        val result = if (jsonService.hasApiV2Token()) {
            try {
                jsonService.fetchNotificationsV2(safePage)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                htmlService.fetchNotifications(safePage)
            }
        } else {
            htmlService.fetchNotifications(safePage)
        }

        if (safePage == 1) {
            _unreadCount.value = 0
        }
        return result
    }
}
