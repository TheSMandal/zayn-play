package app.netlify.zaynplay.engine

import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.aac.AdtsExtractor
import androidx.media3.extractor.amr.AmrExtractor
import androidx.media3.extractor.mkv.MatroskaExtractor
import androidx.media3.extractor.mkv.UpdatedMatroskaExtractor
import androidx.media3.extractor.mp3.Mp3Extractor
import androidx.media3.extractor.mp4.FragmentedMp4Extractor
import androidx.media3.extractor.mp4.Mp4Extractor
import androidx.media3.extractor.text.DefaultSubtitleParserFactory
import androidx.media3.extractor.text.SubtitleParser
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory
import androidx.media3.extractor.ts.TsExtractor

/**
 * Media3 1.4.1 adaptation of CloudStream's UpdatedDefaultExtractorsFactory.
 *
 * The reference is a full copy of a newer (1.9.x) DefaultExtractorsFactory and
 * cannot compile against 1.4.1 (FileTypes, createExtractors(uri, headers),
 * AviExtractor, ts.AdtsExtractor, Mp4 GOP-dependency flags, ... do not exist
 * there). Instead this delegates every format to the stock 1.4.1
 * [DefaultExtractorsFactory] — same extractor set, same order, same flags —
 * and swaps only the stock [MatroskaExtractor] for [UpdatedMatroskaExtractor],
 * which follows secondary SeekHead elements to find cues at the back of an
 * MKV file so such files become seekable instead of freezing/unseekable.
 *
 * Setter surface mirrors the stock factory methods ZaynPlayer already uses,
 * so wiring is a one-word change (see ZaynPlayer.extractorsFactory()).
 * Subtitle transcoding defaults match stock 1.4.1 (enabled,
 * [DefaultSubtitleParserFactory]); they are constructor parameters rather
 * than setters because ExtractorsFactory only gained those setter methods
 * after 1.4.1.
 */
@UnstableApi
class UpdatedDefaultExtractorsFactory(
    private val subtitleParserFactory: SubtitleParser.Factory = DefaultSubtitleParserFactory(),
    private val textTrackTranscodingEnabled: Boolean = true,
) : ExtractorsFactory {

    private val delegate = DefaultExtractorsFactory()
        .setSubtitleParserFactory(subtitleParserFactory)
        .experimentalSetTextTrackTranscodingEnabled(textTrackTranscodingEnabled)

    private var matroskaFlags: @UpdatedMatroskaExtractor.Flags Int = 0

    @Synchronized
    fun setConstantBitrateSeekingEnabled(
        constantBitrateSeekingEnabled: Boolean,
    ): UpdatedDefaultExtractorsFactory {
        delegate.setConstantBitrateSeekingEnabled(constantBitrateSeekingEnabled)
        return this
    }

    @Synchronized
    fun setConstantBitrateSeekingAlwaysEnabled(
        constantBitrateSeekingAlwaysEnabled: Boolean,
    ): UpdatedDefaultExtractorsFactory {
        delegate.setConstantBitrateSeekingAlwaysEnabled(constantBitrateSeekingAlwaysEnabled)
        return this
    }

    @Synchronized
    fun setAdtsExtractorFlags(
        flags: @AdtsExtractor.Flags Int,
    ): UpdatedDefaultExtractorsFactory {
        delegate.setAdtsExtractorFlags(flags)
        return this
    }

    @Synchronized
    fun setAmrExtractorFlags(
        flags: @AmrExtractor.Flags Int,
    ): UpdatedDefaultExtractorsFactory {
        delegate.setAmrExtractorFlags(flags)
        return this
    }

    /**
     * Sets flags for [UpdatedMatroskaExtractor] instances. Leave
     * [UpdatedMatroskaExtractor.FLAG_DISABLE_SEEK_FOR_CUES] unset (the
     * default) so cues at the back of the file are fetched and the file
     * is seekable.
     */
    @Synchronized
    fun setMatroskaExtractorFlags(
        flags: @UpdatedMatroskaExtractor.Flags Int,
    ): UpdatedDefaultExtractorsFactory {
        matroskaFlags = flags
        delegate.setMatroskaExtractorFlags(flags)
        return this
    }

    @Synchronized
    fun setMp4ExtractorFlags(
        flags: @Mp4Extractor.Flags Int,
    ): UpdatedDefaultExtractorsFactory {
        delegate.setMp4ExtractorFlags(flags)
        return this
    }

    @Synchronized
    fun setFragmentedMp4ExtractorFlags(
        flags: @FragmentedMp4Extractor.Flags Int,
    ): UpdatedDefaultExtractorsFactory {
        delegate.setFragmentedMp4ExtractorFlags(flags)
        return this
    }

    @Synchronized
    fun setMp3ExtractorFlags(
        flags: @Mp3Extractor.Flags Int,
    ): UpdatedDefaultExtractorsFactory {
        delegate.setMp3ExtractorFlags(flags)
        return this
    }

    @Synchronized
    fun setTsExtractorMode(
        mode: @TsExtractor.Mode Int,
    ): UpdatedDefaultExtractorsFactory {
        delegate.setTsExtractorMode(mode)
        return this
    }

    @Synchronized
    fun setTsExtractorFlags(
        flags: @DefaultTsPayloadReaderFactory.Flags Int,
    ): UpdatedDefaultExtractorsFactory {
        delegate.setTsExtractorFlags(flags)
        return this
    }

    @Synchronized
    fun setTsExtractorTimestampSearchBytes(
        timestampSearchBytes: Int,
    ): UpdatedDefaultExtractorsFactory {
        delegate.setTsExtractorTimestampSearchBytes(timestampSearchBytes)
        return this
    }

    @Synchronized
    override fun createExtractors(): Array<Extractor> =
        delegate.createExtractors().map { extractor ->
            if (extractor is MatroskaExtractor) {
                UpdatedMatroskaExtractor(
                    subtitleParserFactory,
                    matroskaFlags or
                        if (textTrackTranscodingEnabled) {
                            0
                        } else {
                            UpdatedMatroskaExtractor.FLAG_EMIT_RAW_SUBTITLE_DATA
                        },
                )
            } else {
                extractor
            }
        }.toTypedArray()
}
