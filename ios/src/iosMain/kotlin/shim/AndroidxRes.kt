package androidx.compose.ui.res

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import app.learnbrowser.Icons
import app.learnbrowser.Texts

@Composable fun stringResource(id: Int, vararg args: Any?): String = Texts.get(id, *args)
@Composable fun pluralStringResource(id: Int, count: Int, vararg args: Any?): String = Texts.plural(id, count, *args)
@Composable fun painterResource(id: Int) = rememberVectorPainter(remember(id) { Icons.get(id) })
