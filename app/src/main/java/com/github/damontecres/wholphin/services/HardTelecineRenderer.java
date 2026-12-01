package com.github.damontecres.wholphin.services;

import android.os.Handler;
import android.view.Surface;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.decoder.CryptoConfig;
import androidx.media3.decoder.Decoder;
import androidx.media3.decoder.DecoderException;
import androidx.media3.decoder.DecoderInputBuffer;
import androidx.media3.decoder.VideoDecoderOutputBuffer;
import androidx.media3.exoplayer.DecoderReuseEvaluation;
import androidx.media3.exoplayer.RendererCapabilities;
import androidx.media3.exoplayer.video.DecoderVideoRenderer;
import androidx.media3.exoplayer.video.VideoRendererEventListener;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;

@UnstableApi
public final class HardTelecineRenderer extends DecoderVideoRenderer {
    private static final boolean AVAILABLE;

    static {
        boolean loaded;
        try {
            System.loadLibrary("wholphin_ivtc");
            loaded = true;
        } catch (UnsatisfiedLinkError error) {
            loaded = false;
        }
        AVAILABLE = loaded;
    }

    private final kotlin.jvm.functions.Function0<Boolean> enabled;

    public HardTelecineRenderer(long joiningTimeMs, Handler handler,
            VideoRendererEventListener events, int droppedFrameLimit,
            kotlin.jvm.functions.Function0<Boolean> enabled) {
        super(joiningTimeMs, handler, events, droppedFrameLimit);
        this.enabled = enabled;
    }

    @Override
    public String getName() {
        return "HardTelecineMpeg2Renderer";
    }

    @Override
    public int supportsFormat(Format format) {
        if (!AVAILABLE || !enabled.invoke() || !MimeTypes.VIDEO_MPEG2.equals(format.sampleMimeType)
                || format.height != 480 || format.width <= 0 || format.width > 720 || format.cryptoType != C.CRYPTO_TYPE_NONE) {
            return RendererCapabilities.create(C.FORMAT_UNSUPPORTED_TYPE);
        }
        return RendererCapabilities.create(C.FORMAT_HANDLED);
    }

    @Override
    protected IvtcDecoder createDecoder(Format format, CryptoConfig cryptoConfig)
            throws DecoderException {
        return new IvtcDecoder(format);
    }

    @Override
    protected void setDecoderOutputMode(int outputMode) {
        // The test renderer posts frames to an Android Surface.
    }

    @Override
    protected void renderOutputBufferToSurface(VideoDecoderOutputBuffer output, Surface surface)
            throws DecoderException {
        try {
            if (!present(surface, output.data, output.width, output.height)) {
                throw new DecoderException("Could not present reconstructed film frame");
            }
        } finally {
            output.release();
        }
    }

    @Override
    protected DecoderReuseEvaluation canReuseDecoder(String name, Format oldFormat, Format newFormat) {
        return new DecoderReuseEvaluation(name, oldFormat, newFormat,
                DecoderReuseEvaluation.REUSE_RESULT_NO,
                DecoderReuseEvaluation.DISCARD_REASON_VIDEO_RESOLUTION_CHANGED);
    }

    private static native boolean present(Surface surface, ByteBuffer pixels, int width, int height);

    private static final class IvtcDecoder
            implements Decoder<DecoderInputBuffer, VideoDecoderOutputBuffer, DecoderException> {
        private final DecoderInputBuffer input = new DecoderInputBuffer(
                DecoderInputBuffer.BUFFER_REPLACEMENT_MODE_DIRECT);
        private final ArrayDeque<VideoDecoderOutputBuffer> output = new ArrayDeque<>();
        private final Format format;
        private long handle;
        private long outputStartUs = Long.MIN_VALUE;
        private boolean leased;

        IvtcDecoder(Format inputFormat) throws DecoderException {
            format = inputFormat.buildUpon().setFrameRate(24000f / 1001).build();
            ensureDecoder();
        }

        private void ensureDecoder() throws DecoderException {
            if (handle == 0) {
                handle = open();
                if (handle == 0) throw new DecoderException("Could not open FFmpeg MPEG-2 IVTC");
            }
        }

        @Override
        public String getName() {
            return "FFmpeg MPEG-2 hard 3:2 IVTC";
        }

        @Override
        public void setOutputStartTimeUs(long timestamp) {
            outputStartUs = timestamp;
        }

        @Override
        public DecoderInputBuffer dequeueInputBuffer() {
            if (leased || !output.isEmpty()) return null;
            leased = true;
            input.clear();
            return input;
        }

        @Override
        public void queueInputBuffer(DecoderInputBuffer buffer) throws DecoderException {
            if (!leased || buffer != input) throw new IllegalStateException("Unexpected decoder buffer");
            leased = false;
            ensureDecoder();
            final boolean eos = buffer.isEndOfStream();
            ByteBuffer data = buffer.data;
            String error = decode(handle, data, data == null ? 0 : data.position(),
                    data == null ? 0 : data.remaining(), buffer.timeUs, eos);
            if (error != null) throw new DecoderException(error);
            if (eos) {
                VideoDecoderOutputBuffer end = new VideoDecoderOutputBuffer(unused -> {});
                end.addFlag(C.BUFFER_FLAG_END_OF_STREAM);
                output.add(end);
            }
        }

        // Called synchronously by JNI, once per filtered output frame.
        private ByteBuffer allocateFrame(long timeUs, int width, int height) {
            if (timeUs < outputStartUs) return null;
            VideoDecoderOutputBuffer buffer = new VideoDecoderOutputBuffer(unused -> {});
            buffer.init(timeUs, C.VIDEO_OUTPUT_MODE_SURFACE_YUV, null);
            buffer.initForPrivateFrame(width, height);
            buffer.format = format;
            buffer.data = ByteBuffer.allocateDirect(width * height * 4);
            output.add(buffer);
            return buffer.data;
        }

        @Override
        public VideoDecoderOutputBuffer dequeueOutputBuffer() {
            return output.poll();
        }

        @Override
        public void flush() {
            output.clear();
            leased = false;
            if (handle != 0) close(handle);
            handle = 0;
        }

        @Override
        public void release() {
            flush();
        }

        private native long open();
        private native void close(long decoder);
        private native String decode(long decoder, ByteBuffer bytes, int offset, int length,
                long pts, boolean eos);
    }
}
