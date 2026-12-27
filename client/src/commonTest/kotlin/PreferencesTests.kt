package qbittorrent

import kotlinx.coroutines.test.runTest
import qbittorrent.models.*
import qbittorrent.models.preferences.*
import kotlin.test.*

class PreferencesTests {

    @Test
    fun preferencesOfEachVersionAreRead() = forEachVersion { server ->
        server.on("app/preferences") { jsonResponse(preferencesJson(server.version)) }

        val preferences = server.client().getPreferences()

        assertEquals("/downloads", preferences.savePath)
        assertEquals(ContentLayout.ORIGINAL, preferences.torrentContentLayout)
        assertEquals(ProxyType.SOCKS5, preferences.proxyType)
        if (server.version == ServerVersion.V5_3) {
            assertEquals("", preferences.exportDir)
            assertFalse(preferences.mailNotificationSslEnabled)
            assertEquals(ShareLimitsMode.MATCH_ANY, preferences.shareLimitsMode)
        } else {
            assertEquals("/export", preferences.exportDir)
            assertTrue(preferences.mailNotificationSslEnabled)
            assertNull(preferences.shareLimitsMode)
        }
    }

    @Test
    fun allActionsAtTheLimitAreRead() = forEachVersion { server ->
        val client = server.client()

        val actions = (0..4).map { action ->
            server.on("app/preferences") { jsonResponse(preferencesJson(server.version, maxRatioAction = action)) }
            client.getPreferences().maxRatioAction
        }

        assertEquals(
            listOf(
                MaxRatioAction.PAUSE_TORRENT,
                MaxRatioAction.REMOVE_TORRENT,
                MaxRatioAction.ENABLE_SUPER_SEEDING,
                MaxRatioAction.REMOVE_TORRENT_AND_FILES,
                MaxRatioAction.UNKNOWN,
            ),
            actions,
        )
    }

    @Test
    fun setPreferencesSendsOnlyTheGivenOnes() = forEachVersion { server ->
        server.client().setPreferences {
            QBittorrentPrefs::maxRatioAction set MaxRatioAction.REMOVE_TORRENT_AND_FILES
            QBittorrentPrefs::torrentContentLayout set ContentLayout.SUBFOLDER
            QBittorrentPrefs::addStoppedEnabled set true
            QBittorrentPrefs::proxyType set ProxyType.NONE
            QBittorrentPrefs::bannedIps set listOf("127.0.0.1", "127.0.0.2")
        }

        assertEquals(
            """{"max_ratio_act":3,"torrent_content_layout":"Subfolder","add_stopped_enabled":true,"proxy_type":"None",""" +
                """"banned_IPs":"127.0.0.1\n127.0.0.2"}""",
            server.requests.last().params["json"],
        )
    }

    @Test
    fun unknownValuesCannotBeSet() = runTest {
        assertFailsWith<IllegalArgumentException> {
            FakeServer(ServerVersion.V5_3).client().setPreferences {
                QBittorrentPrefs::maxRatioAction set MaxRatioAction.UNKNOWN
            }
        }
    }

    @Test
    fun passwordsAreNotPrinted() = forEachVersion { server ->
        val names = listOf("mail_notification_password", "proxy_password", "dyndns_password")
        val answer = names.fold(preferencesJson(server.version)) { json, name -> json.replace("\"$name\":\"\"", "\"$name\":\"secret\"") }
        server.on("app/preferences") { jsonResponse(answer) }

        val preferences = server.client().getPreferences()

        assertEquals("secret", preferences.proxyPassword)
        assertFalse("secret" in preferences.toString())
        assertTrue("proxyUsername" in preferences.toString())
    }

    private fun preferencesJson(version: ServerVersion, maxRatioAction: Int = 0): String {
        val versionPreferences = if (version == ServerVersion.V5_3) {
            """"share_limits_mode":"MatchAny","mail_notification_encryption_type":"None","torrent_files_backup_dir":"""""
        } else {
            """"export_dir":"/export","export_dir_fin":"","mail_notification_ssl_enabled":true"""
        }
        return """{$PREFERENCES,"max_ratio_act":$maxRatioAction,$versionPreferences}"""
    }
}

/** Preferences that all versions send. */
private const val PREFERENCES = """
    "add_stopped_enabled":false,"add_trackers":"","add_trackers_enabled":false,"alt_dl_limit":0,"alt_up_limit":0,
    "alternative_webui_enabled":false,"alternative_webui_path":"","announce_ip":"","announce_to_all_tiers":false,
    "announce_to_all_trackers":false,"anonymous_mode":false,"async_io_threads":0,"auto_delete_mode":0,
    "auto_tmm_enabled":false,"autorun_enabled":false,"autorun_program":"","bittorrent_protocol":0,
    "bypass_auth_subnet_whitelist":"","bypass_auth_subnet_whitelist_enabled":false,"bypass_local_auth":false,
    "category_changed_tmm_enabled":false,"checking_memory_use":0,"current_interface_address":"",
    "current_network_interface":"","dht":false,"disk_cache":0,"disk_cache_ttl":0,"dl_limit":0,
    "dont_count_slow_torrents":false,"dyndns_domain":"","dyndns_enabled":false,"dyndns_password":"","dyndns_service":0,
    "dyndns_username":"","embedded_tracker_port":0,"enable_coalesce_read_write":false,"enable_embedded_tracker":false,
    "enable_multi_connections_from_same_ip":false,"enable_piece_extent_affinity":false,
    "enable_upload_suggestions":false,"encryption":0,"file_pool_size":0,"incomplete_files_ext":false,
    "ip_filter_enabled":false,"ip_filter_path":"","ip_filter_trackers":false,"limit_lan_peers":false,
    "limit_tcp_overhead":false,"limit_utp_rate":false,"listen_port":0,"banned_IPs":"127.0.0.1","locale":"","lsd":false,
    "mail_notification_auth_enabled":false,"mail_notification_email":"","mail_notification_enabled":false,
    "mail_notification_password":"","mail_notification_sender":"","mail_notification_smtp":"",
    "mail_notification_username":"","max_active_downloads":0,"max_active_torrents":0,"max_active_uploads":0,
    "max_connec":0,"max_connec_per_torrent":0,"max_inactive_seeding_time":0,"max_inactive_seeding_time_enabled":false,
    "max_ratio":-1,"max_ratio_enabled":false,"max_seeding_time":0,"max_seeding_time_enabled":false,"max_uploads":0,
    "max_uploads_per_torrent":0,"outgoing_ports_max":0,"outgoing_ports_min":0,"pex":false,"preallocate_all":false,
    "proxy_auth_enabled":false,"proxy_ip":"","proxy_password":"","proxy_peer_connections":false,"proxy_port":0,
    "proxy_type":"SOCKS5","proxy_username":"","queueing_enabled":false,"random_port":false,
    "recheck_completed_torrents":false,"resolve_peer_countries":false,"rss_auto_downloading_enabled":false,
    "rss_download_repack_proper_episodes":false,"rss_max_articles_per_feed":0,"rss_processing_enabled":false,
    "rss_refresh_interval":0,"rss_smart_episode_filters":"","save_path":"/downloads",
    "save_path_changed_tmm_enabled":false,"save_resume_data_interval":0,"scan_dirs":{"/watch":0,"/other":"/target"},
    "schedule_from_hour":0,"schedule_from_min":0,"schedule_to_hour":0,"schedule_to_min":0,"scheduler_days":0,
    "scheduler_enabled":false,"send_buffer_low_watermark":0,"send_buffer_watermark":0,"send_buffer_watermark_factor":0,
    "slow_torrent_dl_rate_threshold":0,"slow_torrent_inactive_timer":0,"slow_torrent_ul_rate_threshold":0,
    "socket_backlog_size":0,"stop_tracker_timeout":0,"temp_path":"","temp_path_enabled":false,
    "torrent_changed_tmm_enabled":false,"torrent_content_layout":"Original","torrent_stop_condition":"None",
    "up_limit":0,"upload_choking_algorithm":0,"upload_slots_behavior":0,"upnp":false,"upnp_lease_duration":0,
    "use_https":false,"utp_tcp_mixed_mode":0,"web_ui_address":"","web_ui_ban_duration":0,
    "web_ui_clickjacking_protection_enabled":false,"web_ui_csrf_protection_enabled":false,
    "web_ui_custom_http_headers":"","web_ui_domain_list":"","web_ui_host_header_validation_enabled":false,
    "web_ui_https_cert_path":"","web_ui_https_key_path":"","web_ui_max_auth_fail_count":0,"web_ui_port":0,
    "web_ui_secure_cookie_enabled":false,"web_ui_session_timeout":0,"web_ui_upnp":false,
    "web_ui_use_custom_http_headers_enabled":false,"web_ui_username":"admin"
"""
