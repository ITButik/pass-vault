package com.itbutik.passvault

import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.itbutik.passvault.ui.*
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Real key presses, because a selected text box can swallow them. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class PanelBackTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun backClosesAPanelWhileItsPasswordBoxIsSelected() {
        var open by mutableStateOf(true)
        rule.setContent { Backdrop { BackHandler { open = false }; if (open) SheetPanel("Panel", { open = false }) { SecretField("Password", remember { TextFieldState("abc") }) } } }
        rule.onNodeWithContentDescription("Password").performClick().assertIsFocused()
        rule.runOnUiThread { for (a in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) rule.activity.dispatchKeyEvent(KeyEvent(a, KeyEvent.KEYCODE_BACK)) }
        rule.waitForIdle(); assertFalse(open)
    }
}
