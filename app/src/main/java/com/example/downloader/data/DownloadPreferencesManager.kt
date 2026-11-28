package com.example.downloader.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.core.security.AndroidKeystoreCredentialCipher
import com.example.core.security.CredentialCipher
import com.example.downloader.model.DownloadTask
import com.example.downloader.model.DownloaderSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.downloaderDataStore: DataStore<Preferences> by preferencesDataStore(name = "loopcast_downloader_prefs")

class DownloadPreferencesManager(
    private val context: Context,
    private val credentialCipher: CredentialCipher = AndroidKeystoreCredentialCipher()
) {

    private object Keys {
        val MAX_CONCURRENT = intPreferencesKey("dl_max_concurrent")
        val MAX_QUEUE_SIZE = intPreferencesKey("dl_max_queue_size")
        val DEFAULT_QUALITY = stringPreferencesKey("dl_default_quality")
        val DEFAULT_AUDIO_FORMAT = stringPreferencesKey("dl_default_audio_format")
        val DEFAULT_AUDIO_BITRATE = intPreferencesKey("dl_default_audio_bitrate")
        val AUTO_FORMAT_SELECTION = booleanPreferencesKey("dl_auto_format_selection")
        val AUTO_MERGE_AV = booleanPreferencesKey("dl_auto_merge_av")
        val FILENAME_TEMPLATE = stringPreferencesKey("dl_filename_template")
        val WIFI_ONLY = booleanPreferencesKey("dl_wifi_only")
        val MOBILE_DATA_WARNING = booleanPreferencesKey("dl_mobile_data_warning")
        val NOTIFICATIONS_ENABLED = booleanPreferencesKey("dl_notifications_enabled")
        val BACKGROUND_DOWNLOADING = booleanPreferencesKey("dl_background_downloading")
        val AUTO_RETRY_COUNT = intPreferencesKey("dl_auto_retry_count")
        val DOWNLOAD_SUBTITLES = booleanPreferencesKey("dl_download_subtitles")
        val SUBTITLE_LANGUAGE = stringPreferencesKey("dl_subtitle_language")
        val SUBTITLE_FORMAT = stringPreferencesKey("dl_subtitle_format")
        val EMBED_SUBTITLES = booleanPreferencesKey("dl_embed_subtitles")
        val EMBED_METADATA = booleanPreferencesKey("dl_embed_metadata")
        val EMBED_THUMBNAIL = booleanPreferencesKey("dl_embed_thumbnail")
        val SAVE_DESCRIPTION = booleanPreferencesKey("dl_save_description")
        val CUSTOM_FOLDER_URI = stringPreferencesKey("dl_custom_folder_uri")
        val STORAGE_FOLDER_DISPLAY = stringPreferencesKey("dl_storage_folder_display")
        val DUPLICATE_DETECTION = booleanPreferencesKey("dl_duplicate_detection")
        val AUTO_IMPORT_LIBRARY = booleanPreferencesKey("dl_auto_import_library")
        val AUTO_GENERATE_THUMB = booleanPreferencesKey("dl_auto_generate_thumbnail")
        val FB_GRAPH_TOKEN_ENC = stringPreferencesKey("dl_fb_graph_token_enc")
        val CUSTOM_BEARER_TOKEN_ENC = stringPreferencesKey("dl_custom_bearer_token_enc")
    }

    val settingsFlow: Flow<DownloaderSettings> = context.downloaderDataStore.data.map { prefs ->
        DownloaderSettings(
            maxConcurrentDownloads = (prefs[Keys.MAX_CONCURRENT] ?: 2).coerceIn(1, 5),
            maxQueueSize = (prefs[Keys.MAX_QUEUE_SIZE] ?: 50).coerceIn(10, 200),
            defaultQualityLabel = prefs[Keys.DEFAULT_QUALITY] ?: "Best Available",
            defaultAudioFormat = prefs[Keys.DEFAULT_AUDIO_FORMAT] ?: "MP3",
            defaultAudioBitrateKbps = (prefs[Keys.DEFAULT_AUDIO_BITRATE] ?: 192).coerceIn(64, 320),
            autoFormatSelection = prefs[Keys.AUTO_FORMAT_SELECTION] ?: true,
            autoMergeVideoAudio = prefs[Keys.AUTO_MERGE_AV] ?: true,
            filenameTemplate = prefs[Keys.FILENAME_TEMPLATE] ?: "%(title)s [%(height)sp].%(ext)s",
            wifiOnly = prefs[Keys.WIFI_ONLY] ?: false,
            mobileDataWarning = prefs[Keys.MOBILE_DATA_WARNING] ?: true,
            notificationsEnabled = prefs[Keys.NOTIFICATIONS_ENABLED] ?: true,
            backgroundDownloadingEnabled = prefs[Keys.BACKGROUND_DOWNLOADING] ?: true,
            autoRetryCount = (prefs[Keys.AUTO_RETRY_COUNT] ?: 2).coerceIn(0, 5),
            downloadSubtitlesByDefault = prefs[Keys.DOWNLOAD_SUBTITLES] ?: false,
            preferredSubtitleLanguage = prefs[Keys.SUBTITLE_LANGUAGE] ?: "en",
            preferredSubtitleFormat = prefs[Keys.SUBTITLE_FORMAT] ?: "SRT",
            embedSubtitles = prefs[Keys.EMBED_SUBTITLES] ?: false,
            embedMetadata = prefs[Keys.EMBED_METADATA] ?: true,
            embedThumbnail = prefs[Keys.EMBED_THUMBNAIL] ?: true,
            saveDescription = prefs[Keys.SAVE_DESCRIPTION] ?: false,
            customFolderUri = prefs[Keys.CUSTOM_FOLDER_URI]?.takeIf { it.isNotBlank() },
            storageFolderDisplay = prefs[Keys.STORAGE_FOLDER_DISPLAY] ?: DownloadTask.DEFAULT_FOLDER_DISPLAY,
            duplicateDetectionEnabled = prefs[Keys.DUPLICATE_DETECTION] ?: true,
            autoImportToLibrary = prefs[Keys.AUTO_IMPORT_LIBRARY] ?: true,
            autoGenerateThumbnail = prefs[Keys.AUTO_GENERATE_THUMB] ?: true,
            hasFacebookGraphToken = !prefs[Keys.FB_GRAPH_TOKEN_ENC].isNullOrBlank(),
            hasCustomBearerToken = !prefs[Keys.CUSTOM_BEARER_TOKEN_ENC].isNullOrBlank()
        )
    }

    suspend fun updateMaxConcurrent(value: Int) {
        context.downloaderDataStore.edit { it[Keys.MAX_CONCURRENT] = value.coerceIn(1, 5) }
    }

    suspend fun updateMaxQueueSize(value: Int) {
        context.downloaderDataStore.edit { it[Keys.MAX_QUEUE_SIZE] = value.coerceIn(10, 200) }
    }

    suspend fun updateDefaultQuality(label: String) {
        context.downloaderDataStore.edit { it[Keys.DEFAULT_QUALITY] = label }
    }

    suspend fun updateDefaultAudioFormat(format: String) {
        context.downloaderDataStore.edit { it[Keys.DEFAULT_AUDIO_FORMAT] = format }
    }

    suspend fun updateDefaultAudioBitrate(kbps: Int) {
        context.downloaderDataStore.edit { it[Keys.DEFAULT_AUDIO_BITRATE] = kbps.coerceIn(64, 320) }
    }

    suspend fun updateAutoFormatSelection(enabled: Boolean) {
        context.downloaderDataStore.edit { it[Keys.AUTO_FORMAT_SELECTION] = enabled }
    }

    suspend fun updateAutoMergeVideoAudio(enabled: Boolean) {
        context.downloaderDataStore.edit { it[Keys.AUTO_MERGE_AV] = enabled }
    }

    suspend fun updateFilenameTemplate(template: String) {
        val clean = template.trim().ifBlank { "%(title)s [%(height)sp].%(ext)s" }
        context.downloaderDataStore.edit { it[Keys.FILENAME_TEMPLATE] = clean }
    }

    suspend fun updateWifiOnly(enabled: Boolean) {
        context.downloaderDataStore.edit { it[Keys.WIFI_ONLY] = enabled }
    }

    suspend fun updateMobileDataWarning(enabled: Boolean) {
        context.downloaderDataStore.edit { it[Keys.MOBILE_DATA_WARNING] = enabled }
    }

    suspend fun updateNotificationsEnabled(enabled: Boolean) {
        context.downloaderDataStore.edit { it[Keys.NOTIFICATIONS_ENABLED] = enabled }
    }

    suspend fun updateBackgroundDownloading(enabled: Boolean) {
        context.downloaderDataStore.edit { it[Keys.BACKGROUND_DOWNLOADING] = enabled }
    }

    suspend fun updateAutoRetryCount(count: Int) {
        context.downloaderDataStore.edit { it[Keys.AUTO_RETRY_COUNT] = count.coerceIn(0, 5) }
    }

    suspend fun updateSubtitlePreferences(
        downloadByDefault: Boolean,
        language: String,
        format: String,
        embed: Boolean
    ) {
        context.downloaderDataStore.edit {
            it[Keys.DOWNLOAD_SUBTITLES] = downloadByDefault
            it[Keys.SUBTITLE_LANGUAGE] = language.trim().ifBlank { "en" }
            it[Keys.SUBTITLE_FORMAT] = format
            it[Keys.EMBED_SUBTITLES] = embed
        }
    }

    suspend fun updateMetadataPreferences(
        embedMetadata: Boolean,
        embedThumbnail: Boolean,
        saveDescription: Boolean
    ) {
        context.downloaderDataStore.edit {
            it[Keys.EMBED_METADATA] = embedMetadata
            it[Keys.EMBED_THUMBNAIL] = embedThumbnail
            it[Keys.SAVE_DESCRIPTION] = saveDescription
        }
    }

    suspend fun updateCustomFolder(treeUriString: String?, displayLabel: String) {
        context.downloaderDataStore.edit { prefs ->
            if (treeUriString.isNullOrBlank()) {
                prefs.remove(Keys.CUSTOM_FOLDER_URI)
                prefs[Keys.STORAGE_FOLDER_DISPLAY] = DownloadTask.DEFAULT_FOLDER_DISPLAY
            } else {
                prefs[Keys.CUSTOM_FOLDER_URI] = treeUriString
                prefs[Keys.STORAGE_FOLDER_DISPLAY] = displayLabel
            }
        }
    }

    suspend fun updateDuplicateDetection(enabled: Boolean) {
        context.downloaderDataStore.edit { it[Keys.DUPLICATE_DETECTION] = enabled }
    }

    suspend fun updateAutoImportToLibrary(enabled: Boolean) {
        context.downloaderDataStore.edit { it[Keys.AUTO_IMPORT_LIBRARY] = enabled }
    }

    suspend fun updateAutoGenerateThumbnail(enabled: Boolean) {
        context.downloaderDataStore.edit { it[Keys.AUTO_GENERATE_THUMB] = enabled }
    }

    suspend fun saveFacebookGraphToken(rawToken: String?) {
        val trimmed = rawToken?.trim().orEmpty()
        context.downloaderDataStore.edit { prefs ->
            if (trimmed.isEmpty()) {
                prefs.remove(Keys.FB_GRAPH_TOKEN_ENC)
            } else {
                prefs[Keys.FB_GRAPH_TOKEN_ENC] = credentialCipher.encrypt(trimmed)
            }
        }
    }

    suspend fun getFacebookGraphToken(): String? {
        val enc = context.downloaderDataStore.data.first()[Keys.FB_GRAPH_TOKEN_ENC]
            ?.takeIf { it.isNotBlank() } ?: return null
        return runCatching { credentialCipher.decrypt(enc) }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    suspend fun saveCustomBearerToken(rawToken: String?) {
        val trimmed = rawToken?.trim().orEmpty()
        context.downloaderDataStore.edit { prefs ->
            if (trimmed.isEmpty()) {
                prefs.remove(Keys.CUSTOM_BEARER_TOKEN_ENC)
            } else {
                prefs[Keys.CUSTOM_BEARER_TOKEN_ENC] = credentialCipher.encrypt(trimmed)
            }
        }
    }

    suspend fun getCustomBearerToken(): String? {
        val enc = context.downloaderDataStore.data.first()[Keys.CUSTOM_BEARER_TOKEN_ENC]
            ?.takeIf { it.isNotBlank() } ?: return null
        return runCatching { credentialCipher.decrypt(enc) }.getOrNull()?.takeIf { it.isNotBlank() }
    }
}
