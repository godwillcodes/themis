package codes.godwill.themis.ui.screens

import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.text.AnnotatedString
import androidx.test.ext.junit.runners.AndroidJUnit4
import codes.godwill.themis.R
import codes.godwill.themis.testing.TestApp
import codes.godwill.themis.ui.preview.SampleData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The picker's free-text note is private, so it is kept in memory only: what the sheet hands to
 * the saved-state Bundle (which the system can write to disk) never holds it.
 */
@RunWith(AndroidJUnit4::class)
@Config(application = TestApp::class)
class CategoryPickerNoteTest {

    @Test fun `a typed note is not in the saved state`() {
        val registry = SaveableStateRegistry(restoredValues = null) { true }
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        activity.setContent {
            CompositionLocalProvider(LocalSaveableStateRegistry provides registry) {
                CategoryPickerContent(SampleData.picker, onAnswer = {})
            }
        }
        shadowOf(Looper.getMainLooper()).idle()

        val root = findRoot(activity.window.decorView)
        val label = activity.getString(R.string.picker_note_label)
        val field = root.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true).single { node ->
            SemanticsActions.SetText in node.config &&
                node.config.getOrElse(SemanticsProperties.Text) { emptyList() }.any { it.text == label }
        }
        val note = "synthetic private note"
        field.config[SemanticsActions.SetText].action!!.invoke(AnnotatedString(note))
        shadowOf(Looper.getMainLooper()).idle()
        val typed = root.semanticsOwner.getAllSemanticsNodes(true).first { it.id == field.id }.config[SemanticsProperties.EditableText].text
        assertEquals("the note was typed", note, typed)

        val saved = registry.performSave().values.flatten()
        assertFalse("the note is not in the saved state", saved.any { holds(it, note) })
    }

    private fun holds(value: Any?, text: String): Boolean = when (value) {
        null -> false
        is State<*> -> holds(value.value, text)
        is Iterable<*> -> value.any { holds(it, text) }
        is Map<*, *> -> value.values.any { holds(it, text) }
        else -> value.toString().contains(text)
    }

    private fun findRoot(view: View): ViewRootForTest {
        if (view is ViewRootForTest) return view
        if (view is ViewGroup) for (i in 0 until view.childCount) runCatching { return findRoot(view.getChildAt(i)) }
        error("no compose root")
    }
}
