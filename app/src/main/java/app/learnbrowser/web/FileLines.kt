package app.learnbrowser.web

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.mkv.MatroskaExtractor
import androidx.media3.extractor.mp4.FragmentedMp4Extractor
import androidx.media3.extractor.mp4.Mp4Extractor
import androidx.media3.extractor.text.CueDecoder
import androidx.media3.extractor.text.DefaultSubtitleParserFactory
import java.io.EOFException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel

/** One line of subtitles, in seconds. */
data class Line(val start: Double, val end: Double, val text: String)

/** Subtitles inside of a video file. */
data class LinesTrack(val id: Int, val language: String, val name: String, val isForced: Boolean)

/**
 * Reads the subtitles that are inside of a file from its beginning to its end, apart from playing it: the player needs them
 * before their time comes. Pictures and sound are jumped over, so even a long film takes only some seconds.
 */
@OptIn(UnstableApi::class)
class FileLines(private val file: FileChannel, private val onTracks: (List<LinesTrack>) -> Unit, private val onLines: (Int, List<Line>) -> Unit, private val isStopped: () -> Boolean = { false }) {
    private class Track(val id: Int) : TrackOutput {
        var format: Format? = null
        val lines = mutableListOf<Line>()
        private val decoder = CueDecoder()
        private var data = ByteArray(0)
        val isLines get() = format?.sampleMimeType == MimeTypes.APPLICATION_MEDIA3_CUES && format?.codecs !in PICTURES

        override fun format(format: Format) {
            this.format = format
        }

        override fun sampleData(input: DataReader, length: Int, allowEndOfInput: Boolean, part: Int): Int {
            if (!isLines && input is ExtractorInput) return input.skip(length)
            val bytes = ByteArray(length)
            val count = input.read(bytes, 0, length)
            if (count < 0) return if (allowEndOfInput) C.RESULT_END_OF_INPUT else throw EOFException()
            if (isLines) data += bytes.copyOf(count)
            return count
        }

        override fun sampleData(source: ParsableByteArray, length: Int, part: Int) {
            if (!isLines) return source.skipBytes(length)
            data += ByteArray(length).also { source.readBytes(it, 0, length) }
        }

        override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, crypto: TrackOutput.CryptoData?) {
            if (!isLines) return
            val from = data.size - offset - size
            val found = decoder.decode(timeUs, data, from, size)
            data = data.copyOfRange(from + size, data.size)
            val start = timeUs / 1e6
            // Until then the line before has been shown, if it does not know its end.
            lines.lastOrNull()?.let { if (it.end == Double.MAX_VALUE) lines[lines.lastIndex] = it.copy(end = start) }
            val text = found.cues.mapNotNull { it.text?.toString()?.trim()?.ifEmpty { null } }.joinToString("\n")
            if (text.isNotEmpty()) lines += Line(start, if (found.durationUs == C.TIME_UNSET) Double.MAX_VALUE else start + found.durationUs / 1e6, text)
        }
    }

    private val tracks = LinkedHashMap<Int, Track>()
    private var areKnown = false
    private val output = object : ExtractorOutput {
        override fun track(id: Int, type: Int): TrackOutput = tracks.getOrPut(id) { Track(id) }
        override fun endTracks() {
            areKnown = true
        }

        override fun seekMap(map: SeekMap) = Unit
    }

    /** Files of other kinds have no subtitles that can be read. Whoever knows the place of the file may close it meanwhile. */
    fun read() {
        val parsers = DefaultSubtitleParserFactory()
        val extractor = listOf<() -> Extractor>({ MatroskaExtractor(parsers) }, { FragmentedMp4Extractor(parsers) }, { Mp4Extractor(parsers) })
            .map { it() }.firstOrNull { runCatching { it.sniff(Input(file, 0)) }.getOrDefault(false) } ?: return
        try {
            extractor.init(output)
            var input = Input(file, 0)
            val place = PositionHolder()
            var wereTold = false
            var toldAt = System.nanoTime()
            while (!isStopped()) {
                val result = extractor.read(input, place)
                if (areKnown && !wereTold) {
                    wereTold = true
                    val found = tracks.values.filter { it.isLines }
                    onTracks(found.map { track ->
                        val format = track.format!!
                        LinesTrack(track.id, format.language.orEmpty(), format.label.orEmpty(), format.selectionFlags and C.SELECTION_FLAG_FORCED != 0)
                    })
                    if (found.isEmpty()) return
                }
                if (result == Extractor.RESULT_SEEK) input = Input(file, place.position)
                if (result == Extractor.RESULT_END_OF_INPUT) break
                if (System.nanoTime() - toldAt > PART_NS) {
                    toldAt = System.nanoTime()
                    tell(isEnd = false)
                }
            }
        } finally {
            // What has been read of a broken file is good too.
            if (!isStopped()) tell(isEnd = true)
            extractor.release()
        }
    }

    private fun tell(isEnd: Boolean) {
        for (track in tracks.values.filter { it.isLines }) {
            // The end of the last one may not be known yet.
            val ready = track.lines.takeWhile { isEnd || it.end != Double.MAX_VALUE }.map { if (it.end == Double.MAX_VALUE) it.copy(end = it.start + 5) else it }
            if (ready.isEmpty()) continue
            onLines(track.id, ready)
            track.lines.subList(0, ready.size).clear()
        }
    }

    /** A file from [place] on. What is skipped is not read. */
    private class Input(private val file: FileChannel, private var place: Long) : ExtractorInput {
        private val size = file.size()
        private var peek = place
        private val buffer = ByteBuffer.allocate(16 * 1024)
        private var bufferAt = -1L
        private var bufferSize = 0

        private fun take(at: Long, target: ByteArray, offset: Int, length: Int): Int {
            if (at >= size) return C.RESULT_END_OF_INPUT
            if (length > buffer.capacity()) return file.read(ByteBuffer.wrap(target, offset, length), at)
            if (bufferAt < 0 || at < bufferAt || at >= bufferAt + bufferSize) {
                buffer.clear()
                bufferSize = file.read(buffer, at)
                bufferAt = at
                if (bufferSize <= 0) return C.RESULT_END_OF_INPUT
            }
            val from = (at - bufferAt).toInt()
            val count = minOf(length, bufferSize - from)
            System.arraycopy(buffer.array(), from, target, offset, count)
            return count
        }

        private fun takeFully(at: Long, target: ByteArray, offset: Int, length: Int, mayEnd: Boolean): Boolean {
            var done = 0
            while (done < length) {
                val count = take(at + done, target, offset + done, length - done)
                if (count < 0) if (mayEnd && done == 0) return false else throw EOFException()
                done += count
            }
            return true
        }

        private fun goTo(at: Long) {
            place = at
            peek = at
        }

        override fun read(target: ByteArray, offset: Int, length: Int): Int = take(place, target, offset, length).also { if (it > 0) goTo(place + it) }
        override fun readFully(target: ByteArray, offset: Int, length: Int, allowEndOfInput: Boolean): Boolean = takeFully(place, target, offset, length, allowEndOfInput).also { if (it) goTo(place + length) }
        override fun readFully(target: ByteArray, offset: Int, length: Int) {
            readFully(target, offset, length, false)
        }

        override fun skip(length: Int): Int {
            if (place >= size) return C.RESULT_END_OF_INPUT
            val count = minOf(length.toLong(), size - place).toInt()
            goTo(place + count)
            return count
        }

        override fun skipFully(length: Int, allowEndOfInput: Boolean): Boolean {
            if (place >= size && allowEndOfInput && length > 0) return false
            if (place + length > size) throw EOFException()
            goTo(place + length)
            return true
        }

        override fun skipFully(length: Int) {
            skipFully(length, false)
        }

        override fun peek(target: ByteArray, offset: Int, length: Int): Int = take(peek, target, offset, length).also { if (it > 0) peek += it }
        override fun peekFully(target: ByteArray, offset: Int, length: Int, allowEndOfInput: Boolean): Boolean = takeFully(peek, target, offset, length, allowEndOfInput).also { if (it) peek += length }
        override fun peekFully(target: ByteArray, offset: Int, length: Int) {
            peekFully(target, offset, length, false)
        }

        override fun advancePeekPosition(length: Int, allowEndOfInput: Boolean): Boolean {
            if (peek >= size && allowEndOfInput && length > 0) return false
            if (peek + length > size) throw EOFException()
            peek += length
            return true
        }

        override fun advancePeekPosition(length: Int) {
            advancePeekPosition(length, false)
        }

        override fun resetPeekPosition() {
            peek = place
        }

        override fun getPeekPosition() = peek
        override fun getPosition() = place
        override fun getLength() = size
        override fun <E : Throwable> setRetryPosition(position: Long, e: E) {
            goTo(position)
            throw e
        }
    }

    private companion object {
        const val PART_NS = 700_000_000L

        /** Subtitles of discs are drawn, not written. */
        val PICTURES = setOf(MimeTypes.APPLICATION_PGS, MimeTypes.APPLICATION_VOBSUB, MimeTypes.APPLICATION_DVBSUBS)
    }
}
