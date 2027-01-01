package app.learnbrowser.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.learnbrowser.BrowserViewModel
import app.learnbrowser.R
import app.learnbrowser.books.Book
import app.learnbrowser.books.BookException

@Composable
fun BooksScreen(model: BrowserViewModel, onBack: () -> Unit) = SubScreen(stringResource(R.string.books), onBack) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(model::addBook) }
    BooksContent(
        model.books, { model.bookPages.store.place(it.id).chapter }, model.addingBook, model.bookProblem,
        // Phones do not know the type of FB2 files, so all files are offered.
        onAdd = { picker.launch(arrayOf("*/*")) }, model::show, model::removeBook,
    )
}

@Composable
fun BooksContent(
    books: List<Book>,
    chapterOf: (Book) -> Int,
    adding: Boolean,
    problem: BookException.Reason?,
    onAdd: () -> Unit,
    onOpen: (Book) -> Unit,
    onRemove: (Book) -> Unit,
) = Column {
    Button(onAdd, Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), enabled = !adding) {
        Text(stringResource(if (adding) R.string.adding_book else R.string.add_book))
    }
    if (adding) LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 20.dp))
    if (problem != null) {
        val text = when (problem) {
            BookException.Reason.UNKNOWN_FORMAT -> R.string.book_unknown_format
            BookException.Reason.PROTECTED -> R.string.book_protected
            BookException.Reason.BROKEN -> R.string.book_broken
            BookException.Reason.TOO_BIG -> R.string.book_too_big
        }
        Text(stringResource(text), Modifier.padding(horizontal = 20.dp, vertical = 8.dp), color = MaterialTheme.colorScheme.error)
    }
    if (books.isEmpty() && !adding) Text(stringResource(R.string.no_books), Modifier.padding(horizontal = 24.dp, vertical = 12.dp))
    LazyColumn {
        items(books, key = { it.id }) { book ->
            val read = 100 * chapterOf(book) / book.info.chapters.size
            ListItem(
                headlineContent = { Text(book.info.title) },
                supportingContent = {
                    Text(listOf(book.info.author, stringResource(R.string.percent_read, read)).filter { it.isNotEmpty() }.joinToString(" · "))
                },
                trailingContent = { BarButton(R.drawable.ic_delete, R.string.delete) { onRemove(book) } },
                modifier = Modifier.animateItem().clickable(role = Role.Button) { onOpen(book) },
            )
        }
    }
}
