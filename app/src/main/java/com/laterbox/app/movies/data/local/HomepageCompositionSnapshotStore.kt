package com.laterbox.app.movies.data.local

import com.laterbox.app.data.local.dao.IntelligenceDao
import com.laterbox.app.data.local.entity.HomepageCompositionSnapshotEntity
import com.laterbox.app.data.preferences.UserPreferencesRepository
import com.laterbox.app.intelligence.HomepageCompositionV3Dto
import com.laterbox.app.intelligence.model.ComposedHomepageSection
import com.laterbox.app.intelligence.model.HomepageCompositionPlan
import com.laterbox.app.intelligence.model.HomepageSectionType
import com.laterbox.app.movies.domain.model.BecauseYouWatchedGroup
import com.laterbox.app.movies.domain.model.BrowseSection
import com.laterbox.app.movies.domain.model.MediaKind
import com.laterbox.app.movies.domain.model.MovieTitleSummary
import com.laterbox.app.movies.domain.model.MoviesHomeFeed
import com.laterbox.app.movies.domain.model.PersonalizedTitleRecommendation
import com.laterbox.app.movies.domain.model.SectionStyle
import com.laterbox.app.movies.domain.model.SurprisePickResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

data class PersistedHomepageCompositionSnapshot(
    val accountScope: String,
    val schemaVersion: Int = CURRENT_SNAPSHOT_SCHEMA_VERSION,
    val sessionId: String,
    val personalizationEnabled: Boolean,
    val generatedAtMs: Long,
    val feed: MoviesHomeFeed,
    val rankedHeroBanners: List<MovieTitleSummary> = emptyList(),
    val eiHeroPicks: List<PersonalizedTitleRecommendation> = emptyList(),
    val becauseYouWatchedGroups: List<BecauseYouWatchedGroup> = emptyList(),
    val personalizedForYouRail: List<PersonalizedTitleRecommendation> = emptyList(),
    val isPersonalizationActive: Boolean = false,
    val recentlyAddedRail: List<MovieTitleSummary> = emptyList(),
    val recommendedDiscoveriesRail: List<MovieTitleSummary> = emptyList(),
    val popularInInterestsRail: List<MovieTitleSummary> = emptyList(),
    val newEpisodesRail: List<MovieTitleSummary> = emptyList(),
    val topRatedRail: List<MovieTitleSummary> = emptyList(),
    val personalizedSections: List<BrowseSection> = emptyList(),
    val availableLanguages: List<String> = listOf("All"),
    val surprisePick: SurprisePickResult? = null,
    val homepagePlan: HomepageCompositionPlan? = null,
    val activeV3Composition: HomepageCompositionV3Dto? = null
) {
    companion object {
        const val CURRENT_SNAPSHOT_SCHEMA_VERSION = 1
    }
}

interface HomepageCompositionSnapshotStore {
    suspend fun loadLatestSnapshot(
        expectedScope: String,
        expectedPersonalization: Boolean
    ): PersistedHomepageCompositionSnapshot?

    suspend fun saveSnapshot(snapshot: PersistedHomepageCompositionSnapshot)

    suspend fun clearScopeSnapshot(accountScope: String)

    suspend fun clearAllSnapshots()
}

class RoomHomepageCompositionSnapshotStore(
    private val intelligenceDao: IntelligenceDao,
    private val userPreferencesRepository: UserPreferencesRepository,
    private val nowMs: () -> Long = { System.currentTimeMillis() }
) : HomepageCompositionSnapshotStore {

    override suspend fun loadLatestSnapshot(
        expectedScope: String,
        expectedPersonalization: Boolean
    ): PersistedHomepageCompositionSnapshot? = withContext(Dispatchers.IO) {
        val activeScope = expectedScope.ifBlank {
            runCatching { userPreferencesRepository.userPreferencesFlow.first().accountScope }.getOrDefault("")
        }.trim()
        if (activeScope.isEmpty()) return@withContext null

        val entity = intelligenceDao.getHomepageCompositionSnapshot(activeScope) ?: return@withContext null
        if (entity.schemaVersion != PersistedHomepageCompositionSnapshot.CURRENT_SNAPSHOT_SCHEMA_VERSION) {
            intelligenceDao.deleteHomepageCompositionSnapshot(activeScope)
            return@withContext null
        }
        if (entity.personalizationEnabled != expectedPersonalization) {
            return@withContext null
        }
        HomepageSnapshotJsonCodec.decode(
            entity = entity
        )?.takeIf { decoded ->
            decoded.feed.sections.isNotEmpty() ||
                decoded.feed.featuredBanners.isNotEmpty() ||
                decoded.rankedHeroBanners.isNotEmpty() ||
                decoded.personalizedForYouRail.isNotEmpty()
        }
    }

    override suspend fun saveSnapshot(snapshot: PersistedHomepageCompositionSnapshot) = withContext(Dispatchers.IO) {
        val scope = snapshot.accountScope.trim()
        if (scope.isEmpty()) return@withContext
        val payloadJson = HomepageSnapshotJsonCodec.encode(snapshot)
        intelligenceDao.upsertHomepageCompositionSnapshot(
            HomepageCompositionSnapshotEntity(
                accountScope = scope,
                schemaVersion = PersistedHomepageCompositionSnapshot.CURRENT_SNAPSHOT_SCHEMA_VERSION,
                sessionId = snapshot.sessionId,
                personalizationEnabled = snapshot.personalizationEnabled,
                generatedAtMs = snapshot.generatedAtMs.takeIf { it > 0L } ?: nowMs(),
                payloadJson = payloadJson
            )
        )
    }

    override suspend fun clearScopeSnapshot(accountScope: String) = withContext(Dispatchers.IO) {
        if (accountScope.isNotBlank()) {
            intelligenceDao.deleteHomepageCompositionSnapshot(accountScope.trim())
        }
    }

    override suspend fun clearAllSnapshots() = withContext(Dispatchers.IO) {
        intelligenceDao.clearAllHomepageCompositionSnapshots()
    }
}

internal object HomepageSnapshotJsonCodec {

    fun encode(snapshot: PersistedHomepageCompositionSnapshot): String = JSONObject().apply {
        put("schemaVersion", snapshot.schemaVersion)
        put("accountScope", snapshot.accountScope)
        put("sessionId", snapshot.sessionId)
        put("personalizationEnabled", snapshot.personalizationEnabled)
        put("generatedAtMs", snapshot.generatedAtMs)
        put("feedJson", MoviesCacheJsonCodec.encodeHomeFeed(snapshot.feed))
        put("rankedHeroBanners", encodeSummaryArray(snapshot.rankedHeroBanners))
        put("eiHeroPicks", JSONArray().apply {
            snapshot.eiHeroPicks.forEach { rec ->
                put(JSONObject().apply {
                    put("item", MoviesCacheJsonCodec.encodeSummary(rec.item))
                    put("score", rec.score)
                    put("rationale", rec.rationale)
                })
            }
        })
        put("becauseYouWatchedGroups", JSONArray().apply {
            snapshot.becauseYouWatchedGroups.forEach { g ->
                put(JSONObject().apply {
                    put("anchorTitle", g.anchorTitle)
                    put("anchorKind", g.anchorKind.wireValue)
                    put("items", encodeSummaryArray(g.items))
                    put("rationale", g.rationale ?: JSONObject.NULL)
                    if (g.itemRationales.isNotEmpty()) {
                        put("itemRationales", JSONObject().apply {
                            g.itemRationales.forEach { (k, v) -> put(k, v) }
                        })
                    }
                })
            }
        })
        put("personalizedForYouRail", JSONArray().apply {
            snapshot.personalizedForYouRail.forEach { rec ->
                put(JSONObject().apply {
                    put("item", MoviesCacheJsonCodec.encodeSummary(rec.item))
                    put("score", rec.score)
                    put("rationale", rec.rationale)
                })
            }
        })
        put("isPersonalizationActive", snapshot.isPersonalizationActive)
        put("recentlyAddedRail", encodeSummaryArray(snapshot.recentlyAddedRail))
        put("recommendedDiscoveriesRail", encodeSummaryArray(snapshot.recommendedDiscoveriesRail))
        put("popularInInterestsRail", encodeSummaryArray(snapshot.popularInInterestsRail))
        put("newEpisodesRail", encodeSummaryArray(snapshot.newEpisodesRail))
        put("topRatedRail", encodeSummaryArray(snapshot.topRatedRail))
        put("personalizedSections", JSONArray().apply {
            snapshot.personalizedSections.forEach { put(MoviesCacheJsonCodec.encodeSection(it)) }
        })
        put("availableLanguages", JSONArray(snapshot.availableLanguages))
        snapshot.surprisePick?.let { sp ->
            put("surprisePick", JSONObject().apply {
                put("pick", MoviesCacheJsonCodec.encodeSummary(sp.pick))
                put("rationale", sp.rationale)
                put("signalTags", JSONArray(sp.signalTags))
            })
        }
        snapshot.homepagePlan?.let { plan ->
            put("homepagePlan", JSONObject().apply {
                put("sessionId", plan.sessionId)
                put("isColdStart", plan.isColdStart)
                put("composedAtMs", plan.composedAtMs)
                put("sections", JSONArray().apply {
                    plan.sections.forEach { s ->
                        put(JSONObject().apply {
                            put("type", s.type.name)
                            put("priorityScore", s.priorityScore)
                            put("reason", s.reason)
                            put("isVisible", s.isVisible)
                        })
                    }
                })
            })
        }
        snapshot.activeV3Composition?.let { comp ->
            put("activeV3Composition", comp.toJson())
        }
    }.toString()

    fun decode(entity: HomepageCompositionSnapshotEntity): PersistedHomepageCompositionSnapshot? = runCatching {
        val obj = JSONObject(entity.payloadJson)
        val feedJson = obj.optString("feedJson", "")
        val feed = MoviesCacheJsonCodec.decodeHomeFeed(feedJson, isOfflineCached = true) ?: return@runCatching null

        val bywArr = obj.optJSONArray("becauseYouWatchedGroups")
        val byw = buildList {
            if (bywArr != null) {
                for (i in 0 until bywArr.length()) {
                    val gObj = bywArr.optJSONObject(i) ?: continue
                    val anchorTitle = gObj.optString("anchorTitle", "").trim()
                    val items = decodeSummaryArray(gObj.optJSONArray("items"))
                    if (anchorTitle.isNotEmpty() && items.isNotEmpty()) {
                        val ratObj = gObj.optJSONObject("itemRationales")
                        val itemRationales = buildMap<String, String> {
                            if (ratObj != null) {
                                val keys = ratObj.keys()
                                while (keys.hasNext()) {
                                    val k = keys.next()
                                    val v = ratObj.optString(k, "")
                                    if (v.isNotBlank()) put(k, v)
                                }
                            }
                        }
                        add(
                            BecauseYouWatchedGroup(
                                anchorTitle = anchorTitle,
                                anchorKind = MediaKind.fromWire(gObj.optString("anchorKind")),
                                items = items,
                                rationale = gObj.optString("rationale", "").takeIf { it.isNotBlank() && !gObj.isNull("rationale") },
                                itemRationales = itemRationales
                            )
                        )
                    }
                }
            }
        }

        val pickedArr = obj.optJSONArray("personalizedForYouRail")
        val picked = buildList {
            if (pickedArr != null) {
                for (i in 0 until pickedArr.length()) {
                    val rObj = pickedArr.optJSONObject(i) ?: continue
                    val itemObj = rObj.optJSONObject("item") ?: continue
                    add(
                        PersonalizedTitleRecommendation(
                            item = MoviesCacheJsonCodec.decodeSummary(itemObj),
                            score = rObj.optDouble("score", 0.0),
                            rationale = rObj.optString("rationale", "Tailored to your viewing activity")
                        )
                    )
                }
            }
        }

        val secArr = obj.optJSONArray("personalizedSections")
        val sections = buildList {
            if (secArr != null) {
                for (i in 0 until secArr.length()) {
                    val sec = secArr.optJSONObject(i) ?: continue
                    add(
                        BrowseSection(
                            id = sec.optString("id"),
                            title = sec.optString("title"),
                            subtitle = if (sec.isNull("subtitle")) null else sec.optString("subtitle").takeIf { it.isNotBlank() },
                            style = SectionStyle.entries.firstOrNull { it.name == sec.optString("style") } ?: SectionStyle.RAIL,
                            items = decodeSummaryArray(sec.optJSONArray("items"))
                        )
                    )
                }
            }
        }

        val langsArr = obj.optJSONArray("availableLanguages")
        val langs = buildList {
            if (langsArr != null) {
                for (i in 0 until langsArr.length()) {
                    langsArr.optString(i).takeIf { it.isNotBlank() }?.let(::add)
                }
            }
        }.ifEmpty { listOf("All") }

        val surpriseObj = obj.optJSONObject("surprisePick")
        val surprise = surpriseObj?.let { sObj ->
            val pObj = sObj.optJSONObject("pick") ?: return@let null
            val tagsArr = sObj.optJSONArray("signalTags")
            val tags = buildList {
                if (tagsArr != null) {
                    for (i in 0 until tagsArr.length()) {
                        tagsArr.optString(i).takeIf { it.isNotBlank() }?.let(::add)
                    }
                }
            }
            SurprisePickResult(
                pick = MoviesCacheJsonCodec.decodeSummary(pObj),
                rationale = sObj.optString("rationale", "Picked for you"),
                signalTags = tags
            )
        }

        val planObj = obj.optJSONObject("homepagePlan")
        val plan = planObj?.let { pObj ->
            val pSecArr = pObj.optJSONArray("sections")
            val pSections = buildList {
                if (pSecArr != null) {
                    for (i in 0 until pSecArr.length()) {
                        val sObj = pSecArr.optJSONObject(i) ?: continue
                        val secType = HomepageSectionType.entries.firstOrNull { it.name == sObj.optString("type") }
                            ?: continue
                        add(
                            ComposedHomepageSection(
                                type = secType,
                                priorityScore = sObj.optDouble("priorityScore", 0.5),
                                reason = sObj.optString("reason", ""),
                                isVisible = sObj.optBoolean("isVisible", true)
                            )
                        )
                    }
                }
            }
            if (pSections.isEmpty()) null else HomepageCompositionPlan(
                sessionId = pObj.optString("sessionId", entity.sessionId),
                isColdStart = pObj.optBoolean("isColdStart", false),
                sections = pSections,
                composedAtMs = pObj.optLong("composedAtMs", entity.generatedAtMs)
            )
        }

        val v3Comp = obj.optJSONObject("activeV3Composition")?.let { HomepageCompositionV3Dto.fromJson(it) }

        val heroPicksArr = obj.optJSONArray("eiHeroPicks")
        val heroPicks = buildList {
            if (heroPicksArr != null) {
                for (i in 0 until heroPicksArr.length()) {
                    val rObj = heroPicksArr.optJSONObject(i) ?: continue
                    val itemObj = rObj.optJSONObject("item") ?: continue
                    add(
                        PersonalizedTitleRecommendation(
                            item = MoviesCacheJsonCodec.decodeSummary(itemObj),
                            score = rObj.optDouble("score", 0.0),
                            rationale = rObj.optString("rationale", "Picked for you")
                        )
                    )
                }
            }
        }

        PersistedHomepageCompositionSnapshot(
            accountScope = entity.accountScope,
            schemaVersion = entity.schemaVersion,
            sessionId = entity.sessionId,
            personalizationEnabled = entity.personalizationEnabled,
            generatedAtMs = entity.generatedAtMs,
            feed = feed,
            rankedHeroBanners = decodeSummaryArray(obj.optJSONArray("rankedHeroBanners")),
            eiHeroPicks = heroPicks,
            becauseYouWatchedGroups = byw,
            personalizedForYouRail = picked,
            isPersonalizationActive = obj.optBoolean("isPersonalizationActive", entity.personalizationEnabled),
            recentlyAddedRail = decodeSummaryArray(obj.optJSONArray("recentlyAddedRail")),
            recommendedDiscoveriesRail = decodeSummaryArray(obj.optJSONArray("recommendedDiscoveriesRail")),
            popularInInterestsRail = decodeSummaryArray(obj.optJSONArray("popularInInterestsRail")),
            newEpisodesRail = decodeSummaryArray(obj.optJSONArray("newEpisodesRail")),
            topRatedRail = decodeSummaryArray(obj.optJSONArray("topRatedRail")),
            personalizedSections = sections,
            availableLanguages = langs,
            surprisePick = surprise,
            homepagePlan = plan,
            activeV3Composition = v3Comp
        )
    }.getOrNull()

    private fun encodeSummaryArray(items: List<MovieTitleSummary>): JSONArray =
        JSONArray().apply { items.forEach { put(MoviesCacheJsonCodec.encodeSummary(it)) } }

    private fun decodeSummaryArray(arr: JSONArray?): List<MovieTitleSummary> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { add(MoviesCacheJsonCodec.decodeSummary(it)) }
            }
        }
    }
}
