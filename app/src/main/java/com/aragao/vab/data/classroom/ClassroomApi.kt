package com.aragao.vab.data.classroom

import android.net.Uri
import com.aragao.vab.core.classroom.ClassroomAccount
import com.aragao.vab.core.classroom.ClassroomAssignment
import com.aragao.vab.core.classroom.ClassroomCourse
import com.aragao.vab.core.classroom.ClassroomFeed
import com.aragao.vab.core.classroom.ClassroomMaterial
import com.aragao.vab.core.classroom.classroomDueInstant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.IOException
import java.net.URL
import java.net.URLEncoder
import java.time.DateTimeException
import javax.net.ssl.HttpsURLConnection

internal class ClassroomHttpException(val status: Int, val reason: Reason? = null) : IOException() {
    enum class Reason { ACCOUNT_BLOCKED, INSUFFICIENT_SCOPE, API_DISABLED }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        fun fromResponse(status: Int, body: String): ClassroomHttpException {
            val error = runCatching { json.decodeFromString<ErrorResponse>(body).error }.getOrNull()
            val reason = when {
                error?.message?.startsWith("@ClassroomApiDisabled ") == true ||
                    error?.message?.startsWith("@ClassroomDisabled ") == true -> Reason.ACCOUNT_BLOCKED
                error?.details.orEmpty().any { it.reason == "ACCESS_TOKEN_SCOPE_INSUFFICIENT" } -> Reason.INSUFFICIENT_SCOPE
                error?.details.orEmpty().any { it.reason == "SERVICE_DISABLED" } -> Reason.API_DISABLED
                else -> null
            }
            return ClassroomHttpException(status, reason)
        }

        @Serializable
        private data class ErrorResponse(val error: ApiError)

        @Serializable
        private data class ApiError(val message: String = "", val details: List<ErrorDetail> = emptyList())

        @Serializable
        private data class ErrorDetail(val reason: String = "")
    }
}

internal class ClassroomApi(
    private val fetchJson: suspend (String, String, List<Pair<String, String?>>) -> String = ::fetchClassroomJson
) {
    private val json = Json { ignoreUnknownKeys = true }

    private fun encodeCourseId(id: String): String =
        URLEncoder.encode(id, Charsets.UTF_8.name()).replace("+", "%20")

    suspend fun loadFeed(token: String, fallbackEmail: String? = null): ClassroomFeed = withContext(Dispatchers.IO) {
        val profile = try {
            get<Profile>(token, "userProfiles/me", "fields" to "id,emailAddress,name(fullName)")
        } catch (error: ClassroomHttpException) {
            if (error.status == 403 && !fallbackEmail.isNullOrBlank()) {
                Profile(id = fallbackEmail, emailAddress = fallbackEmail)
            } else {
                throw error
            }
        }
        val resolvedEmail = profile.emailAddress.ifBlank {
            fallbackEmail?.takeIf(String::isNotBlank)
                ?: profile.name?.fullName?.takeIf(String::isNotBlank)
                ?: "Conta Google (${profile.id})"
        }
        val account = ClassroomAccount(profile.id.ifBlank { resolvedEmail }, resolvedEmail)
        if (account.id.isBlank()) throw IOException("Conta do Classroom incompleta")
        val courses = loadPages(
            fetch = { pageToken ->
                get<CoursePage>(
                    token, "courses",
                    "studentId" to "me",
                    "courseStates" to "ACTIVE",
                    "fields" to "nextPageToken,courses(id,name,section)",
                    "pageToken" to pageToken
                )
            },
            entries = CoursePage::courses,
            nextPage = CoursePage::nextPageToken
        ).distinctBy(Course::id).map {
            ClassroomCourse(it.id, listOfNotNull(it.name, it.section?.takeIf(String::isNotBlank)).joinToString(" · "))
        }

        val assignments = courses.flatMap { course ->
            val path = "courses/${encodeCourseId(course.id)}/courseWork"
            val work = loadPages(
                fetch = { pageToken ->
                    get<WorkPage>(
                        token, path,
                        "courseWorkStates" to "PUBLISHED",
                        "fields" to "nextPageToken,courseWork(id,title,description,materials,alternateLink,dueDate,dueTime,multipleChoiceQuestion)",
                        "pageToken" to pageToken
                    )
                },
                entries = WorkPage::courseWork,
                nextPage = WorkPage::nextPageToken
            )
            if (work.isEmpty()) return@flatMap emptyList()

            val submissions = loadPages(
                fetch = { pageToken ->
                    get<SubmissionPage>(
                        token, "$path/-/studentSubmissions",
                        "userId" to "me",
                        "fields" to "nextPageToken,studentSubmissions(courseWorkId,state)",
                        "pageToken" to pageToken
                    )
                },
                entries = SubmissionPage::studentSubmissions,
                nextPage = SubmissionPage::nextPageToken
            ).associateBy(Submission::courseWorkId)

            work.distinctBy(CourseWork::id).map { it.toAssignment(course.id, submissions[it.id]?.state) }
        }

        ClassroomFeed(account, courses, assignments, System.currentTimeMillis())
    }

    private suspend fun <P, T> loadPages(
        fetch: suspend (String?) -> P,
        entries: (P) -> List<T>,
        nextPage: (P) -> String?
    ): List<T> = buildList {
        val seen = mutableSetOf<String>()
        var token: String? = null
        do {
            val page = fetch(token)
            addAll(entries(page))
            token = nextPage(page)?.takeIf(String::isNotBlank)
            if (token != null && !seen.add(token)) throw IOException("Token de página repetido")
        } while (token != null)
    }

    private suspend inline fun <reified T> get(
        token: String,
        path: String,
        vararg query: Pair<String, String?>
    ): T = json.decodeFromString(fetchJson(token, path, query.toList()))

    @Serializable
    private data class ProfileName(val fullName: String = "")

    @Serializable
    private data class Profile(val id: String = "", val emailAddress: String = "", val name: ProfileName? = null)

    @Serializable
    private data class CoursePage(val courses: List<Course> = emptyList(), val nextPageToken: String? = null)

    @Serializable
    private data class Course(val id: String, val name: String, val section: String? = null)

    @Serializable
    private data class WorkPage(val courseWork: List<CourseWork> = emptyList(), val nextPageToken: String? = null)

    @Serializable
    private data class CourseWork(
        val id: String,
        val title: String,
        val description: String = "",
        val materials: List<Material> = emptyList(),
        val alternateLink: String? = null,
        val dueDate: DateParts? = null,
        val dueTime: TimeParts? = null,
        val multipleChoiceQuestion: Choices? = null
    ) {
        fun toAssignment(courseId: String, submissionState: String?): ClassroomAssignment {
            val due = try {
                dueDate?.let { classroomDueInstant(it.year, it.month, it.day, dueTime?.hours, dueTime?.minutes, dueTime?.seconds) }
            } catch (_: DateTimeException) {
                null
            }
            return ClassroomAssignment(
                courseId = courseId,
                id = id,
                title = title,
                instructions = description,
                materials = materials.mapNotNull(Material::toClassroomMaterial),
                choices = multipleChoiceQuestion?.choices.orEmpty(),
                url = alternateLink,
                dueEpochSeconds = due?.epochSecond,
                submissionState = submissionState
            )
        }
    }

    @Serializable
    private data class DateParts(val year: Int, val month: Int, val day: Int)

    @Serializable
    private data class TimeParts(val hours: Int = 0, val minutes: Int = 0, val seconds: Int = 0)

    @Serializable
    private data class Choices(val choices: List<String> = emptyList())

    @Serializable
    private data class SubmissionPage(
        val studentSubmissions: List<Submission> = emptyList(),
        val nextPageToken: String? = null
    )

    @Serializable
    private data class Submission(val courseWorkId: String, val state: String? = null)

    @Serializable
    private data class Material(
        val driveFile: DriveMaterial? = null,
        val link: LinkMaterial? = null,
        val youtubeVideo: YouTubeMaterial? = null,
        val form: FormMaterial? = null
    ) {
        fun toClassroomMaterial(): ClassroomMaterial? = when {
            driveFile != null -> ClassroomMaterial(
                driveFile.driveFile?.title.orEmpty().ifBlank { "Arquivo do Google Drive" },
                driveFile.driveFile?.alternateLink
            )
            link != null -> ClassroomMaterial(link.title.ifBlank { link.url ?: "Link" }, link.url)
            youtubeVideo != null -> ClassroomMaterial(youtubeVideo.title.ifBlank { "Vídeo do YouTube" }, youtubeVideo.alternateLink)
            form != null -> ClassroomMaterial(form.title.ifBlank { "Formulário" }, form.formUrl)
            else -> null
        }
    }

    @Serializable
    private data class DriveMaterial(val driveFile: DriveFile? = null)

    @Serializable
    private data class DriveFile(val title: String = "", val alternateLink: String? = null)

    @Serializable
    private data class LinkMaterial(val title: String = "", val url: String? = null)

    @Serializable
    private data class YouTubeMaterial(val title: String = "", val alternateLink: String? = null)

    @Serializable
    private data class FormMaterial(val title: String = "", val formUrl: String? = null)
}

private suspend fun fetchClassroomJson(
    token: String,
    path: String,
    query: List<Pair<String, String?>>
): String = withContext(Dispatchers.IO) {
    val url = Uri.parse("https://classroom.googleapis.com/v1/$path").buildUpon()
    for ((key, value) in query) {
        if (value != null) url.appendQueryParameter(key, value)
    }
    val connection = URL(url.build().toString()).openConnection() as HttpsURLConnection
    try {
        connection.connectTimeout = 12_000
        connection.readTimeout = 20_000
        connection.instanceFollowRedirects = false
        connection.setRequestProperty("Accept", "application/json")
        connection.setRequestProperty("Authorization", "Bearer $token")
        val status = connection.responseCode
        if (status !in 200..299) {
            val body = connection.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            android.util.Log.w("ClassroomApi", "HTTP $status em $path: $body")
            throw ClassroomHttpException.fromResponse(status, body)
        }
        connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
    } finally {
        connection.disconnect()
    }
}
