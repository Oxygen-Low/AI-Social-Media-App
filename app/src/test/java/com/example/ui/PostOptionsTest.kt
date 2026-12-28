package com.example.ui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.assertIsNotEnabled
import com.example.ui.screens.ThreadScreen
import androidx.compose.ui.test.performClick
import com.example.data.local.PostCommentEntity
import com.example.data.local.SocialPostEntity
import com.example.ui.components.SocialPostCard
import com.example.ui.theme.AiSocialMediaTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PostOptionsTest {
    @get:Rule val compose = createComposeRule()
    private val calls = mutableListOf<Pair<String, Boolean>>()
    private val loading = mutableStateOf(false)

    private fun showCard(user: Boolean = false, replied: Boolean = false) {
        val post = SocialPostEntity("post", "author", user, "Original post")
        val reply = PostCommentEntity("reply", post.id, "me", replied, "Me", "me", textContent = "Hi")
        val item = PostWithDetails(post, "Author", "author", null, "", listOf(reply))
        compose.setContent {
            AiSocialMediaTheme {
                SocialPostCard(
                    item = item, onCardClick = { error("Unexpected navigation") },
                    onAuthorClick = {}, onLikeClick = {}, onRepostClick = {},
                    onRetryImageClick = {}, onDeleteClick = null,
                    regenerating = loading.value,
                    onRegeneratePost = { id, confirmed ->
                        calls.add(id to confirmed)
                        loading.value = true
                    }
                )
            }
        }
    }

    private fun selectRegenerate() {
        compose.onNodeWithContentDescription("Post options").performClick()
        compose.onNodeWithText("Regenerate post").performClick()
    }

    @Test fun aiPostRegeneratesImmediatelyAndShowsSkeleton() {
        showCard()
        selectRegenerate()
        compose.onNodeWithContentDescription("Regenerating post").assertIsDisplayed()
        compose.onNodeWithContentDescription("Post options").assertDoesNotExist()
        compose.onNodeWithText("Original post").assertDoesNotExist()
        assertEquals(listOf("post" to false), calls)
        compose.runOnIdle { loading.value = false }
        compose.onNodeWithText("Original post").assertIsDisplayed()
    }

    @Test fun userReplyRequiresConfirmation() {
        showCard(replied = true)
        selectRegenerate()
        compose.onNodeWithText("Cancel").performClick()
        compose.runOnIdle { assertEquals(0, calls.size) }
        selectRegenerate()
        compose.onNodeWithText("Regenerate").performClick()
        compose.runOnIdle { assertEquals(listOf("post" to true), calls) }
    }

    @Test fun userPostHasNoMenu() {
        showCard(user = true)
        compose.onNodeWithContentDescription("Post options").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w480dp-h1400dp")
    fun onlySelectedAiCommentShowsSkeleton() {
        val post = SocialPostEntity("post", "user", true, "My post")
        val first = PostCommentEntity("first", post.id, "ai", false, "Maya", "maya", textContent = "Hello")
        val user = PostCommentEntity("mine", post.id, "user", true, "Me", "me", textContent = "Hi")
        val reply = first.copy(id = "reply", textContent = "How are you?")
        val state = mutableStateOf<AiTaskState>(AiTaskState.Idle)
        val selected = mutableListOf<Pair<String, String>>()
        compose.setContent {
            AiSocialMediaTheme {
                ThreadScreen(
                    postDetails = PostWithDetails(post, "Me", "me", null, "", listOf(first, user, reply)),
                    threadTaskState = state.value, onBack = {}, onOpenAuthor = { _, _ -> },
                    onLikePost = {}, onRepost = {}, onRetryImage = {}, regeneratingPosts = emptySet(),
                    onRegeneratePost = { _, _ -> }, onSendReply = {}, onDismissError = {},
                    onRegenerateComment = { postId, id ->
                        selected.add(postId to id)
                        state.value = AiTaskState.Loading("Regenerating comment", id)
                    }
                )
            }
        }
        compose.onNodeWithTag("comment_options_mine").assertDoesNotExist()
        compose.onNodeWithTag("comment_options_reply").performClick()
        compose.onNodeWithText("Regenerate comment").performClick()
        compose.onNodeWithContentDescription("Regenerating comment").assertIsDisplayed()
        compose.onNodeWithTag("comment_options_first").assertIsNotEnabled()
        compose.onNodeWithText("Hi").assertIsDisplayed()
        compose.onNodeWithTag("comment_options_reply").assertDoesNotExist()
        compose.runOnIdle { state.value = AiTaskState.Idle }
        compose.onNodeWithTag("comment_options_reply").assertIsDisplayed()
        assertEquals(listOf("post" to "reply"), selected)
    }
}
