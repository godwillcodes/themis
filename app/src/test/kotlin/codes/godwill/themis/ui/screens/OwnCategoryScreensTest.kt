package codes.godwill.themis.ui.screens

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import codes.godwill.themis.core.categories.CategoryCatalog
import codes.godwill.themis.core.categories.CategoryId
import codes.godwill.themis.core.categories.CategoryTree
import codes.godwill.themis.core.categories.OwnCategories
import codes.godwill.themis.core.categories.OwnCategoryEdit
import codes.godwill.themis.testing.TestApp
import codes.godwill.themis.ui.model.Categories
import codes.godwill.themis.ui.model.CategoryPickerUi
import codes.godwill.themis.ui.model.CategoryUi
import codes.godwill.themis.ui.model.NewCategoryUi
import codes.godwill.themis.ui.model.OwnCategoriesUi
import codes.godwill.themis.ui.preview.SampleData
import codes.godwill.themis.ui.theme.ThemisTheme
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The picker offers only what the data shows plus the owner's own categories, and makes a new one
 * in place; Settings renames and deletes them. Synthetic names only.
 */
@RunWith(AndroidJUnit4::class)
@Config(application = TestApp::class)
class OwnCategoryScreensTest {

    @get:Rule val compose = createEmptyComposeRule()

    private val own = OwnCategories.fold(listOf(OwnCategoryEdit("own_aaaaaaaaaa", "Boda rides", 1)))
    private val catalog = CategoryCatalog.build(setOf(CategoryTree.of("food.groceries"), CategoryTree.PEOPLE), own)

    private fun picker(groups: Boolean = true) = SampleData.picker.copy(
        suggestions = emptyList(),
        groups = if (groups) Categories.offered(catalog) else emptyList(),
        parents = if (groups) Categories.parents(catalog) else emptyList(),
        takenNames = Categories.takenNames(own),
    )

    private val activities = mutableListOf<org.robolectric.android.controller.ActivityController<ComponentActivity>>()

    /** What a test shows; taken away at the end of each test. */
    private var shown by mutableStateOf(true)

    /**
     * A focused text field keeps its cursor blinking, which the next test's idling waits on for
     * ever: each test's content is taken away and its activity ended.
     */
    @After fun tearDown() {
        shown = false
        compose.waitForIdle()
        activities.forEach { it.pause().stop().destroy() }
    }

    private fun show(fontScale: Float = 1f, content: @Composable () -> Unit) {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        activities += controller
        val activity = controller.get()
        activity.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                ThemisTheme { if (shown) content() }
            }
        }
    }

    private fun showPicker(state: CategoryPickerUi, answers: MutableList<CategoryAnswer>, skips: MutableList<Unit> = mutableListOf(), fontScale: Float = 1f) =
        show(fontScale) { CategoryPickerContent(state, onAnswer = { answers += it }, onSkip = { skips += Unit }) }

    @Test fun `the picker lists only offered categories and the owner's own, never invented ones`() {
        showPicker(picker(), mutableListOf())
        compose.onNodeWithText("Groceries").assertExists()
        compose.onNodeWithText("Boda rides").assertExists()
        compose.onNodeWithText("Yours").assertExists()
        for (invented in listOf("Eating out", "Family", "Friends", "Gift", "Other", "Salary")) {
            compose.onNodeWithText(invented).assertDoesNotExist()
        }
    }

    @Test fun `a picker built without a list offers nothing, never the whole built-in list`() {
        assertTrue(CategoryPickerUi(SampleData.picker.transaction!!, emptyList()).groups.isEmpty())
    }

    @Test fun `choosing an own category answers with its ID`() {
        val answers = mutableListOf<CategoryAnswer>()
        showPicker(picker(), answers)
        compose.onNodeWithText("Boda rides").performScrollTo().performClick()
        assertEquals("own_aaaaaaaaaa", answers.single().category.id)
        assertNull(answers.single().newCategory)
    }

    @Test fun `adding your own category makes it and chooses it in one go, under the group picked`() {
        val answers = mutableListOf<CategoryAnswer>()
        showPicker(picker(), answers)
        compose.onNodeWithText("Add your own category").performScrollTo().performClick()
        compose.onNode(hasSetTextAction() and hasText("Name")).performScrollTo().performTextInput("  Office lunches ")
        compose.onNode(hasText("Food") and hasClickAction()).performScrollTo().performClick()
        compose.onNodeWithText("Add and use it").performScrollTo().performClick()
        val answer = answers.single()
        assertEquals(NewCategoryUi("Office lunches", "food"), answer.newCategory)
        assertTrue(answer.category.isOwn)
        assertEquals("Food", answer.category.parent)
    }

    @Test fun `a name that is taken or empty is refused on the spot, and nothing is answered`() {
        val answers = mutableListOf<CategoryAnswer>()
        showPicker(picker(), answers)
        compose.onNodeWithText("Add your own category").performScrollTo().performClick()
        compose.onNodeWithText("Add and use it").performScrollTo().performClick()
        compose.onNodeWithText("Give it a name first.").assertExists()
        compose.onNode(hasSetTextAction() and hasText("Name")).performTextInput("groceries")
        compose.onNodeWithText("That name’s already taken. Try another.").assertExists()
        compose.onNodeWithText("Add and use it").performScrollTo().performClick()
        compose.onNode(hasSetTextAction() and hasText("Name")).performTextClearance()
        compose.onNode(hasSetTextAction() and hasText("Name")).performTextInput("BODA RIDES")
        compose.onNodeWithText("That name’s already taken. Try another.").assertExists()
        assertTrue(answers.isEmpty())
    }

    @Test fun `with no data yet the picker says so and still offers your own category`() {
        val answers = mutableListOf<CategoryAnswer>()
        showPicker(picker(groups = false), answers)
        compose.onNodeWithText("Nothing to pick from yet", substring = true).assertExists()
        compose.onNodeWithText("Add your own category").performScrollTo().performClick()
        compose.onNode(hasSetTextAction() and hasText("Name")).performTextInput("Boda rides 2")
        compose.onNodeWithText("Add and use it").performScrollTo().performClick()
        assertEquals(NewCategoryUi("Boda rides 2", null), answers.single().newCategory)
    }

    @Test fun `not sure yet leaves it unlabelled`() {
        val answers = mutableListOf<CategoryAnswer>()
        val skips = mutableListOf<Unit>()
        showPicker(picker(), answers, skips)
        compose.onNodeWithContentDescription("Not sure yet. Leaves this one unlabelled for now.").performScrollTo().performClick()
        assertEquals(1, skips.size)
        assertTrue(answers.isEmpty())
    }

    @Test fun `the add flow works at the largest font size`() {
        val answers = mutableListOf<CategoryAnswer>()
        showPicker(picker(), answers, fontScale = 2f)
        compose.onNodeWithText("Add your own category").performScrollTo().performClick()
        compose.onNode(hasSetTextAction() and hasText("Name")).performScrollTo().performTextInput("Chama extras")
        compose.onNodeWithText("Add and use it").performScrollTo().performClick()
        assertEquals("Chama extras", answers.single().newCategory?.name)
    }

    // ---- Settings ----------------------------------------------------------------------------------

    private val settings = OwnCategoriesUi(
        categories = listOf(CategoryUi("own_aaaaaaaaaa", "Boda rides", null, isOwn = true)),
        moveTargets = Categories.offered(catalog),
        takenNames = Categories.takenNames(own),
    )

    @Test fun `settings renames an own category`() {
        val renamed = mutableListOf<Pair<String, String>>()
        show { OwnCategoriesSection(settings, onRename = { id, name -> renamed += id to name }, onDelete = { _, _ -> }) }
        compose.onNodeWithContentDescription("Rename Boda rides").performClick()
        compose.onNode(hasSetTextAction()).performTextClearance()
        compose.onNode(hasSetTextAction()).performTextInput("Matatu and bus")
        compose.onNodeWithText("That name’s already taken. Try another.").assertExists()
        compose.onNode(hasSetTextAction()).performTextClearance()
        compose.onNode(hasSetTextAction()).performTextInput("Boda and tuk-tuk")
        compose.onNodeWithText("Save").performClick()
        assertEquals(listOf("own_aaaaaaaaaa" to "Boda and tuk-tuk"), renamed)
    }

    @Test fun `settings deletes an own category, moving its labels or leaving them unlabelled`() {
        val deleted = mutableListOf<Pair<String, String?>>()
        show { OwnCategoriesSection(settings, onRename = { _, _ -> }, onDelete = { id, to -> deleted += id to to }) }
        compose.onNodeWithContentDescription("Delete Boda rides").performClick()
        // The category itself is not a place to move its labels to.
        compose.onAllNodesWithText("Boda rides").fetchSemanticsNodes().let { assertEquals(1, it.size) }
        compose.onNodeWithText("Food › Groceries").performClick()
        compose.onAllNodesWithText("Delete").onLast().performClick()
        compose.onNodeWithContentDescription("Delete Boda rides").performClick()
        compose.onAllNodesWithText("Delete").onLast().performClick()
        assertEquals(listOf("own_aaaaaaaaaa" to "food.groceries", "own_aaaaaaaaaa" to null), deleted)
    }

    @Test fun `settings with no own categories says how to make one`() {
        show { OwnCategoriesSection(OwnCategoriesUi(), onRename = { _, _ -> }, onDelete = { _, _ -> }) }
        compose.onNodeWithText("None yet", substring = true).assertExists()
        assertEquals(CategoryId("own_aaaaaaaaaa"), own.active.single().id)
    }
}
