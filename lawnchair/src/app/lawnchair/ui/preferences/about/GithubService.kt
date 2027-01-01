package app.lawnchair.ui.preferences.about

import app.lawnchair.util.kotlinxJson
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import retrofit2.http.GET
import retrofit2.http.Path
import retrofit2.http.Query
import retrofit2.http.Streaming
import retrofit2.http.Url

/**
 * Interface for interacting with the GitHub API.
 *
 * This interface defines methods for fetching data from GitHub, such as releases and commits.
 * It uses Retrofit for making HTTP requests and kotlinx.serialization for JSON parsing.
 */
interface GitHubService {
    // Origami: the rolling release the fold workflow publishes on every push to main
    @GET("repos/dawnofwar911/origami/releases/tags/fold-nightly")
    suspend fun getOrigamiNightly(): GitHubRelease

    // Origami: every release, newest first, for the Stable channel (tags v1.0.0 and on)
    @GET("repos/dawnofwar911/origami/releases")
    suspend fun getOrigamiReleases(@Query("per_page") perPage: Int = 30): List<GitHubRelease>

    @GET("repos/{owner}/{repo}/commits")
    suspend fun getRepositoryCommits(
        @Path("owner") owner: String,
        @Path("repo") repo: String,
        @Query("sha") sha: String? = null,
    ): List<GitHubCommit>

    @GET("repos/{owner}/{repo}/compare/{base}...{head}")
    suspend fun compareCommits(
        @Path("owner") owner: String,
        @Path("repo") repo: String,
        @Path("base") base: String,
        @Path("head") head: String,
    ): GitHubCompareResponse

    @Streaming
    @GET
    suspend fun downloadFile(@Url fileUrl: String): ResponseBody
}

/**
 * Represents a GitHub release.
 *
 * @property tagName The tag name of the release.
 * @property assets A list of assets associated with the release.
 */
@Serializable
data class GitHubRelease(
    @SerialName("tag_name")
    val tagName: String,
    @SerialName("target_commitish")
    val targetCommitish: String = "",
    // Origami: the update channels pick releases by these (UpdateChannels.kt)
    val name: String? = null,
    val body: String? = null,
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    val assets: List<GitHubAsset> = emptyList(),
) {
    /**
     * Represents an asset associated with a GitHub release.
     *
     * @property name The name of the asset.
     * @property browserDownloadUrl The URL to download the asset from a browser.
     * @property digest The SHA256 digest of the asset in format "sha256:hash".
     * @property size The size of the asset in bytes.
     */
    @Serializable
    data class GitHubAsset(
        val name: String,
        @SerialName("browser_download_url")
        val browserDownloadUrl: String,
        val digest: String? = null,
        val size: Long? = null,
    ) {
        /**
         * @return The SHA256 hash string, or null if digest is not available or not in expected format.
         */
        val sha256Hash: String?
            get() = digest?.removePrefix("sha256:")?.takeIf { it != digest }
    }
}

/**
 * Represents a GitHub commit.
 *
 * @property sha The SHA hash of the commit.
 * @property commit The commit details.
 * @property author The author of the commit.
 */
@Serializable
data class GitHubCommit(
    val sha: String,
    val commit: CommitDetails,
    val author: Author? = null,
    // Origami: the Updates sheet walks main's first-parent line (UpdateNotes.nightlyEntries)
    val parents: List<Parent> = emptyList(),
) {
    @Serializable
    data class Parent(
        val sha: String,
    )

    @Serializable
    data class CommitDetails(
        val message: String,
        val author: CommitAuthor,
    )

    @Serializable
    data class CommitAuthor(
        val name: String,
        val date: String,
    )

    @Serializable
    data class Author(
        val login: String,
    )
}

/**
 * Represents a GitHub comparison response between two commits.
 *
 * @property commits List of commits between the base and head.
 * @property aheadBy Number of commits ahead.
 * @property behindBy Number of commits behind.
 */
@Serializable
data class GitHubCompareResponse(
    val commits: List<GitHubCommit>,
    @SerialName("ahead_by")
    val aheadBy: Int,
    @SerialName("behind_by")
    val behindBy: Int,
)

internal val gitHubApiRetrofit: Retrofit by lazy {
    Retrofit.Builder()
        .baseUrl(BASE_URL)
        .addConverterFactory(kotlinxJson.asConverterFactory("application/json".toMediaType()))
        .build()
}

private const val BASE_URL = "https://api.github.com/"
