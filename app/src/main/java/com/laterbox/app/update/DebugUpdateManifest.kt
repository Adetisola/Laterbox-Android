package com.laterbox.app.update

import org.json.JSONObject

data class DebugApkAssetInfo(
    val abi: String,
    val name: String,
    val downloadUrl: String,
    val sha256: String,
    val sizeBytes: Long,
)

data class DebugUpdateManifest(
    val channel: String,
    val applicationId: String,
    val versionCode: Int,
    val versionName: String,
    val gitCommitSha: String,
    val buildTimestampUtc: String,
    val signingCertSha256: String,
    val releaseNotes: String,
    val assets: Map<String, DebugApkAssetInfo>,
) {
    fun selectAssetForAbis(supportedAbis: List<String>): DebugApkAssetInfo? {
        for (abi in supportedAbis) {
            assets[abi]?.let { return it }
        }
        return assets["universal"] ?: assets.values.firstOrNull()
    }

    companion object {
        fun parse(jsonText: String): DebugUpdateManifest? = runCatching {
            val root = JSONObject(jsonText)
            val channel = root.optString("channel").trim()
            val applicationId = root.optString("application_id").trim()
            val versionCode = root.optInt("version_code", 0)
            val versionName = root.optString("version_name").trim()
            if (channel.isBlank() || applicationId.isBlank() || versionCode <= 0 || versionName.isBlank()) {
                return null
            }
            val gitCommitSha = root.optString("git_commit_sha").trim()
            val buildTimestampUtc = root.optString("build_timestamp_utc").trim()
            val signingCertSha256 = root.optString("signing_cert_sha256").trim()
                .replace(":", "")
                .lowercase()
            val releaseNotes = root.optString("release_notes").trim()

            val assetsObj = root.optJSONObject("assets") ?: return null
            val assetsMap = linkedMapOf<String, DebugApkAssetInfo>()
            val keys = assetsObj.keys()
            while (keys.hasNext()) {
                val abi = keys.next()
                val obj = assetsObj.optJSONObject(abi) ?: continue
                val name = obj.optString("name").trim()
                val url = obj.optString("download_url").trim()
                val sha256 = obj.optString("sha256").trim().lowercase()
                val sizeBytes = obj.optLong("size_bytes", 0L)
                if (name.isNotBlank() && url.isNotBlank() && sha256.isNotBlank()) {
                    assetsMap[abi] = DebugApkAssetInfo(
                        abi = abi,
                        name = name,
                        downloadUrl = url,
                        sha256 = sha256,
                        sizeBytes = sizeBytes,
                    )
                }
            }
            if (assetsMap.isEmpty()) return null

            DebugUpdateManifest(
                channel = channel,
                applicationId = applicationId,
                versionCode = versionCode,
                versionName = versionName,
                gitCommitSha = gitCommitSha,
                buildTimestampUtc = buildTimestampUtc,
                signingCertSha256 = signingCertSha256,
                releaseNotes = releaseNotes,
                assets = assetsMap,
            )
        }.getOrNull()
    }
}
