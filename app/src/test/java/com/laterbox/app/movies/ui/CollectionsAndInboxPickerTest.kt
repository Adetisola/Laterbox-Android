package com.laterbox.app.movies.ui

import android.content.Context
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.ViewModelStore
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.laterbox.app.data.local.LaterboxDatabase
import com.laterbox.app.data.preferences.UserPreferencesRepository
import com.laterbox.app.data.repository.CollectionRepository
import com.laterbox.app.domain.model.Collection
import com.laterbox.app.movies.data.provider.InternetArchiveMoviesProvider
import com.laterbox.app.movies.data.provider.TmdbOptionalMoviesProvider
import com.laterbox.app.movies.data.provider.TvMazeSeriesProvider
import com.laterbox.app.movies.data.repository.MoviesRepositoryImpl
import com.laterbox.app.movies.domain.model.DataSourceBadge
import com.laterbox.app.movies.domain.model.MediaDetails
import com.laterbox.app.movies.domain.model.MediaKind
import com.laterbox.app.movies.domain.model.MovieTitleSummary
import com.laterbox.app.movies.domain.repository.MoviesRepository
import com.laterbox.app.ui.theme.LaterboxTheme
import com.laterbox.app.util.MainDispatcherRule
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.Executor

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CollectionsAndInboxPickerTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private lateinit var context: Context
    private lateinit var db: LaterboxDatabase
    private lateinit var prefsRepo: UserPreferencesRepository
    private lateinit var collectionRepo: CollectionRepository
    private lateinit var viewModelStore: ViewModelStore
    private var fakeNowMs: Long = 1_760_000_000_000L

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        val directExecutor = Executor { runnable -> runnable.run() }
        db = Room.inMemoryDatabaseBuilder(context, LaterboxDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor(directExecutor)
            .setTransactionExecutor(directExecutor)
            .build()
        prefsRepo = UserPreferencesRepository(
            context,
            PreferenceDataStoreFactory.create { File(context.cacheDir, "col_picker_${System.nanoTime()}.preferences_pb") }
        )
        collectionRepo = CollectionRepository(db.collectionDao(), db.intelligenceDao(), nowMs = { fakeNowMs })
        viewModelStore = ViewModelStore()
    }

    @After
    fun tearDown() {
        viewModelStore.clear()
        db.close()
    }

    @Test
    fun collectionRepository_ordersPickersMostRecentlySelectedFirstWhilePreservingCollectionsScreenOrder() = runTest {
        val idAlpha = collectionRepo.createCollection("Action Vault")
        fakeNowMs += 1_000L
        val idBeta = collectionRepo.createCollection("Comedy Club")
        fakeNowMs += 1_000L
        val idGamma = collectionRepo.createCollection("Sci-Fi Odyssey")

        // CollectionsScreen default alphabetical order remains untouched
        val defaultCols = collectionRepo.collections.first { it.size == 3 }
        assertEquals(listOf("Action Vault", "Comedy Club", "Sci-Fi Odyssey"), defaultCols.map { it.name })

        // Select Action Vault again -> bubbles to #1 in picker recency across Movies & Inbox
        fakeNowMs += 5_000L
        collectionRepo.recordCollectionSelection(idAlpha)

        val recencyCols = collectionRepo.collectionsSortedByRecency.first { it.size == 3 }
        assertEquals(idAlpha, recencyCols.first().id)
        assertEquals(idGamma, recencyCols[1].id)
        assertEquals(idBeta, recencyCols[2].id)
    }

    @Test
    fun movieDetailViewModel_loadDoesNotClobberCollectionsAndCreateFirstCollectionUpdatesImmediately() = runTest {
        val okHttp = OkHttpClient()
        val realMoviesRepo = MoviesRepositoryImpl(
            moviesDao = db.moviesDao(),
            internetArchiveProvider = InternetArchiveMoviesProvider(okHttp, "https://example.invalid"),
            tvMazeProvider = TvMazeSeriesProvider(okHttp, "https://example.invalid"),
            tmdbProvider = TmdbOptionalMoviesProvider(okHttp, { "" }, "https://example.invalid"),
            useSampleFixturesOnlyProvider = { false },
            nowMs = { fakeNowMs }
        )
        val summary = MovieTitleSummary(
            id = "col_fix_1",
            providerId = "ia",
            kind = MediaKind.MOVIE,
            title = "Metropolis",
            sourceBadge = DataSourceBadge.LIVE_INTERNET_ARCHIVE
        )
        val repoWithDetails = object : MoviesRepository by realMoviesRepo {
            override suspend fun getDetails(providerId: String, titleId: String, forceRefresh: Boolean): Result<MediaDetails> {
                delay(20)
                return Result.success(MediaDetails(summary = summary))
            }
        }

        val vm = MovieDetailViewModel(
            moviesRepository = repoWithDetails,
            userPreferencesRepository = prefsRepo,
            collectionRepository = collectionRepo
        )
        vm.load("ia", "col_fix_1")

        // Create collection mid-load and ensure load() never clobbers it back to emptyList()
        val createdId = collectionRepo.createCollection("Favorites")
        advanceUntilIdle()
        withContext(Dispatchers.Default) {
            repeat(120) {
                if (vm.uiState.value.collections.any { it.id == createdId && it.name == "Favorites" } &&
                    vm.uiState.value.details != null
                ) return@withContext
                delay(25)
            }
        }

        assertTrue(vm.uiState.value.collections.any { it.id == createdId && it.name == "Favorites" })
        assertTrue(vm.uiState.value.details != null)

        vm.toggleCollectionMembership(createdId)
        advanceUntilIdle()
        withContext(Dispatchers.Default) {
            repeat(120) {
                if (createdId in vm.uiState.value.memberCollectionIds) return@withContext
                delay(25)
            }
        }
        assertTrue(createdId in vm.uiState.value.memberCollectionIds)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
class MovieCollectionPickerSheetUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun movieCollectionPickerBottomSheet_rendersLargeListScrollablyAndHandlesCreation() {
        val manyCollections = (1..25).map { idx ->
            Collection(id = idx.toLong(), name = "Collection $idx", createdAt = 100L, updatedAt = 100L)
        }
        var selectedId: Long? = null
        var createdName: String? = null

        composeRule.setContent {
            LaterboxTheme {
                var open by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
                androidx.compose.foundation.layout.Box(
                    modifier = androidx.compose.ui.Modifier.fillMaxSize()
                ) {
                    androidx.compose.material3.Button(onClick = { open = true }) {
                        androidx.compose.material3.Text("Open Picker")
                    }
                    if (open) {
                        MovieCollectionPickerBottomSheet(
                            title = "Interstellar",
                            collections = manyCollections,
                            memberCollectionIds = setOf(2L),
                            onSelectCollection = { selectedId = it },
                            onCreateAndAddCollection = { createdName = it },
                            onDismiss = { open = false },
                            sheetTestTag = "movie_collection_picker_dialog"
                        )
                    }
                }
            }
        }

        composeRule.onNodeWithText("Open Picker").performClick()
        composeRule.onNodeWithTag("movie_collection_picker_dialog").assertIsDisplayed()
        composeRule.onNodeWithText("Collection 1").assertIsDisplayed()
        composeRule.onNodeWithText("Create").assertIsDisplayed()
        composeRule.onNodeWithText("Done").assertIsDisplayed()

        composeRule.onNodeWithText("Collection 1").performClick()
        assertEquals(1L, selectedId)

        composeRule.onNodeWithTag("movie_collection_picker_list")
            .performScrollToNode(hasTestTag("collection_picker_item_20"))
        composeRule.onNodeWithText("Collection 20").assertIsDisplayed()
        composeRule.onNodeWithText("Collection 20").performClick()
        assertEquals(20L, selectedId)

        // Sticky controls remain visible even after scrolling a long list
        composeRule.onNodeWithText("Create").assertIsDisplayed()
        composeRule.onNodeWithText("Done").assertIsDisplayed()
        composeRule.onNodeWithText("New collection name").performTextInput("Sci-Fi Vault")
        composeRule.onNodeWithText("Create").performClick()
        assertEquals("Sci-Fi Vault", createdName)
    }
}
