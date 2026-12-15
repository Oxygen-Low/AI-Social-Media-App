package com.example.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateCommitsTest {

    private fun commit(subject: String) = UpdateCommit(subject = subject, dateEpochMs = 0L)

    private fun release(version: String) =
        ReleaseRef(tag = "v$version", versionName = version, publishedAt = "2026-12-15T00:00:00Z")

    /** Fake segment fetcher keyed by (baseTag, headTag); records every call. */
    private fun fakeFetcher(
        segments: Map<Pair<String?, String>, List<UpdateCommit>>,
        calls: MutableList<Pair<String?, String>> = mutableListOf()
    ): (String?, String) -> List<UpdateCommit> = { baseTag, headTag ->
        calls += baseTag to headTag
        segments[baseTag to headTag] ?: error("Unexpected segment $baseTag...$headTag")
    }

    @Test
    fun `commit subject is the first line of the message`() {
        assertEquals("Add reset", AppUpdateRepository.commitSubject("Add reset\n\nBody text"))
        assertEquals("Add reset", AppUpdateRepository.commitSubject("  Add reset  \nBody"))
        assertEquals("", AppUpdateRepository.commitSubject(""))
    }

    @Test
    fun `commit dates parse zulu and offset forms to the same instant`() {
        // 2026-12-15T13:06:25Z == 2026-12-15T15:06:25+02:00
        val expected = 1797339985000L
        assertEquals(expected, AppUpdateRepository.parseCommitDate("2026-12-15T13:06:25Z"))
        assertEquals(expected, AppUpdateRepository.parseCommitDate("2026-12-15T15:06:25+02:00"))
        assertEquals(expected + 123, AppUpdateRepository.parseCommitDate("2026-12-15T13:06:25.123Z"))
    }

    @Test
    fun `blank or invalid commit dates parse to null`() {
        assertNull(AppUpdateRepository.parseCommitDate(null))
        assertNull(AppUpdateRepository.parseCommitDate(""))
        assertNull(AppUpdateRepository.parseCommitDate("not-a-date"))
    }

    @Test
    fun `compare response commits keep subject and committer date only`() {
        val json = """
            {
              "total_commits": 2,
              "commits": [
                {
                  "sha": "a",
                  "commit": {
                    "message": "Add reset\n\nLonger body",
                    "committer": {"date": "2026-12-15T15:06:25+02:00"},
                    "author": {"date": "2026-12-15T01:00:00Z"}
                  }
                },
                {
                  "sha": "b",
                  "commit": {
                    "message": "Second",
                    "author": {"date": "2026-12-15T13:06:25Z"}
                  }
                }
              ]
            }
        """.trimIndent()

        val commits = AppUpdateRepository.parseCompareCommits(json)

        // API order (oldest first) is preserved; no committer -> author date.
        assertEquals(listOf("Add reset", "Second"), commits.map { it.subject })
        assertEquals(listOf(1797339985000L, 1797339985000L), commits.map { it.dateEpochMs })
    }

    @Test
    fun `release refs skip drafts prereleases and blank tags`() {
        val json = """
            [
              {"tag_name": "v1.0.7", "draft": false, "prerelease": false,
               "published_at": "2026-12-15T13:07:10Z"},
              {"tag_name": "v9.9.9", "draft": true, "prerelease": false,
               "published_at": "2026-12-15T13:07:10Z"},
              {"tag_name": "v9.9.8", "draft": false, "prerelease": true,
               "published_at": "2026-12-15T13:07:10Z"},
              {"tag_name": "", "draft": false, "prerelease": false,
               "published_at": "2026-12-15T13:07:10Z"}
            ]
        """.trimIndent()

        val refs = AppUpdateRepository.parseReleaseRefs(json)

        assertEquals(listOf(ReleaseRef("v1.0.7", "1.0.7", "2026-12-15T13:07:10Z")), refs)
    }

    @Test
    fun `multiple commits pushed together form one version group`() {
        // Mirrors the real v1.0.5 -> v1.0.6 -> v1.0.7 history: six commits in
        // 1.0.6, two in 1.0.7. Segments are supplied oldest-first, as the
        // compare API returns them.
        val releases = listOf(release("1.0.7"), release("1.0.5"), release("1.0.6"))
        val calls = mutableListOf<Pair<String?, String>>()
        val fetcher = fakeFetcher(
            segments = mapOf(
                ("v1.0.5" to "v1.0.6") to listOf(
                    "Add reset",
                    "Fix cold-start crash from backup revision collector",
                    "Update AiSocialMediaRepository.kt",
                    "Update build.gradle.kts",
                    "Update release.yml",
                    "Update settings.gradle.kts"
                ).map(::commit),
                ("v1.0.6" to "v1.0.7") to listOf(
                    "Update EventGeneratorSheet.kt",
                    "Update README.md"
                ).map(::commit)
            ),
            calls = calls
        )

        val groups = AppUpdateRepository.buildVersionCommits(releases, "1.0.5", fetchSegment = fetcher)

        assertEquals(
            listOf<Pair<String?, String>>("v1.0.5" to "v1.0.6", "v1.0.6" to "v1.0.7").sortedBy { it.second },
            calls.sortedBy { it.second }
        )
        assertEquals(listOf("1.0.7", "1.0.6"), groups.map { it.versionName })
        assertEquals(
            listOf("Update README.md", "Update EventGeneratorSheet.kt"),
            groups[0].commits.map { it.subject }
        )
        assertEquals(
            listOf(
                "Update settings.gradle.kts",
                "Update release.yml",
                "Update build.gradle.kts",
                "Update AiSocialMediaRepository.kt",
                "Fix cold-start crash from backup revision collector",
                "Add reset"
            ),
            groups[1].commits.map { it.subject }
        )
        assertEquals(8, groups.sumOf { it.commits.size })
    }

    @Test
    fun `at most eight commits are shown and older versions are not fetched`() {
        val calls = mutableListOf<Pair<String?, String>>()
        val fetcher = fakeFetcher(
            segments = mapOf(
                ("v1.0.4" to "v1.0.5") to listOf(commit("Add autosave")),
                ("v1.0.5" to "v1.0.6") to (1..6).map { commit("1.0.6 commit $it") },
                ("v1.0.6" to "v1.0.7") to listOf(commit("1.0.7 a"), commit("1.0.7 b"))
            ),
            calls = calls
        )
        val releases = listOf(release("1.0.4"), release("1.0.5"), release("1.0.6"), release("1.0.7"))

        val groups = AppUpdateRepository.buildVersionCommits(releases, "1.0.4", fetchSegment = fetcher)

        assertEquals(8, groups.sumOf { it.commits.size })
        assertEquals(listOf("1.0.7", "1.0.6"), groups.map { it.versionName })
        // The 8-commit cap is full after 1.0.6, so 1.0.5 is never fetched.
        assertTrue(calls.none { it.second == "v1.0.5" })
    }

    @Test
    fun `cap truncates the oldest shown version to its newest commits`() {
        val fetcher = fakeFetcher(
            segments = mapOf(
                ("v1.0.5" to "v1.0.6") to (1..10).map { commit("commit $it") }
            )
        )
        val releases = listOf(release("1.0.5"), release("1.0.6"))

        val groups = AppUpdateRepository.buildVersionCommits(releases, "1.0.5", fetchSegment = fetcher)

        assertEquals(1, groups.size)
        assertEquals(
            (3..10).reversed().map { "commit $it" },
            groups[0].commits.map { it.subject }
        )
    }

    @Test
    fun `version with no commits is skipped`() {
        // v1.0.3 and v1.0.4 point at the same commit in this repo's history,
        // so the 1.0.4 segment is empty and must not produce a group.
        val fetcher = fakeFetcher(
            segments = mapOf(
                ("v1.0.2" to "v1.0.3") to listOf(
                    commit("limit backup to a max of 10 backups"),
                    commit("Update README.md")
                ),
                ("v1.0.3" to "v1.0.4") to emptyList(),
                ("v1.0.4" to "v1.0.5") to listOf(commit("Add autosave"))
            )
        )
        val releases = listOf(
            release("1.0.2"), release("1.0.3"), release("1.0.4"), release("1.0.5")
        )

        val groups = AppUpdateRepository.buildVersionCommits(releases, "1.0.2", fetchSegment = fetcher)

        assertEquals(listOf("1.0.5", "1.0.3"), groups.map { it.versionName })
        assertEquals(listOf("Add autosave"), groups[0].commits.map { it.subject })
        assertEquals(
            listOf("Update README.md", "limit backup to a max of 10 backups"),
            groups[1].commits.map { it.subject }
        )
    }

    @Test
    fun `up to date fetches nothing and shows nothing`() {
        val calls = mutableListOf<Pair<String?, String>>()
        val fetcher = fakeFetcher(emptyMap(), calls)
        val releases = listOf(release("1.0.6"), release("1.0.7"))

        val groups = AppUpdateRepository.buildVersionCommits(releases, "1.0.7", fetchSegment = fetcher)

        assertTrue(groups.isEmpty())
        assertTrue(calls.isEmpty())
    }

    @Test
    fun `first release is fetched with no base tag`() {
        val calls = mutableListOf<Pair<String?, String>>()
        val fetcher = fakeFetcher(
            segments = mapOf(
                (null to "v1.0.0") to listOf(
                    commit("Initial commit"),
                    commit("initial commit"),
                    commit("Update release.yml")
                )
            ),
            calls = calls
        )

        val groups = AppUpdateRepository.buildVersionCommits(
            releases = listOf(release("1.0.0")),
            currentVersionName = "0.9.0",
            fetchSegment = fetcher
        )

        assertEquals(listOf(null to "v1.0.0"), calls)
        assertEquals(listOf("1.0.0"), groups.map { it.versionName })
        assertEquals(
            listOf("Update release.yml", "initial commit", "Initial commit"),
            groups[0].commits.map { it.subject }
        )
    }
}
