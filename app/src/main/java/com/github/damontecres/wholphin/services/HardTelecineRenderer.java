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
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;


@UnstableApi
public final class HardTelecineRenderer extends DecoderVideoRenderer {
    public static final String DECODER_NAME = "FFmpeg MPEG-2 hard 3:2 IVTC";
    public static final float FILM_FRAME_RATE = 24000f / 1001;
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
    protected void renderOutputBuffer(VideoDecoderOutputBuffer output, long timeUs, Format format)
            throws DecoderException {
        super.renderOutputBuffer(output, timeUs, output.format == null ? format : output.format);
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
        private static final int INPUT_QUEUE_CAPACITY = 8;
        private static final int OUTPUT_HIGH_WATERMARK = 6;

        private final ArrayBlockingQueue<DecoderInputBuffer> inputs =
                new ArrayBlockingQueue<>(INPUT_QUEUE_CAPACITY);
        private final ConcurrentLinkedQueue<VideoDecoderOutputBuffer> output =
                new ConcurrentLinkedQueue<>();
        private final ArrayDeque<VideoDecoderOutputBuffer> available = new ArrayDeque<>();
        private final ExecutorService decodeWorker = Executors.newSingleThreadExecutor(
                task -> new Thread(task, "Wholphin-IVTC"));
        private final Format format;
        private volatile DecoderException failure;
        private volatile long outputStartUs = Long.MIN_VALUE;
        private volatile int generation;
        private DecoderInputBuffer leasedInput;
        private long handle;

        IvtcDecoder(Format inputFormat) throws DecoderException {
            format = inputFormat.buildUpon().setFrameRate(FILM_FRAME_RATE)
                    .setPixelWidthHeightRatio(1f).build();
            for (int i = 0; i < INPUT_QUEUE_CAPACITY; i++) {
                inputs.add(new DecoderInputBuffer(DecoderInputBuffer.BUFFER_REPLACEMENT_MODE_DIRECT));
            }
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
            return DECODER_NAME;
        }

        @Override
        public void setOutputStartTimeUs(long timestamp) {
            outputStartUs = timestamp;
        }

        @Override
        public DecoderInputBuffer dequeueInputBuffer() throws DecoderException {
            if (failure != null) throw failure;
            if (leasedInput != null || output.size() >= OUTPUT_HIGH_WATERMARK) return null;
            leasedInput = inputs.poll();
            if (leasedInput != null) leasedInput.clear();
            return leasedInput;
        }

        @Override
        public void queueInputBuffer(DecoderInputBuffer buffer) {
            if (buffer != leasedInput) throw new IllegalStateException("Unexpected decoder buffer");
            leasedInput = null;
            final int queuedGeneration = generation;
            decodeWorker.execute(() -> {
                try {
                    if (queuedGeneration != generation || failure != null) return;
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
                } catch (DecoderException | RuntimeException error) {
                    failure = new DecoderException("IVTC worker failed: " + error.getMessage(), error);
                } finally {
                    if (writingFrame != null) {
                        writingFrame.release();
                        writingFrame = null;
                    }
                    inputs.add(buffer);
                }
            });
        }

        // Accessed only by the decoder worker during a native decode call.
        private VideoDecoderOutputBuffer writingFrame;

        // Called synchronously by JNI, once per filtered output frame.
        private ByteBuffer allocateFrame(long timeUs, int width, int height) {
            if (timeUs < outputStartUs) return null;
            VideoDecoderOutputBuffer buffer;
            synchronized (available) {
                buffer = available.poll();
            }
            if (buffer == null) buffer = new VideoDecoderOutputBuffer(this::recycle);
            buffer.clear();
            buffer.init(timeUs, C.VIDEO_OUTPUT_MODE_SURFACE_YUV, null);
            buffer.initForPrivateFrame(width, height);
            buffer.format = format;
            final int bytes = width * height * 4;
            if (buffer.data == null || buffer.data.capacity() < bytes) {
                buffer.data = ByteBuffer.allocateDirect(bytes);
            } else {
                buffer.data.clear();
            }
            writingFrame = buffer;
            return buffer.data;
        }

        private void publishFrame() {
            output.add(writingFrame);
            writingFrame = null;
        }

        private void recycle(VideoDecoderOutputBuffer buffer) {
            synchronized (available) {
                if (available.size() < 8) available.add(buffer);
            }
        }

        @Override
        public VideoDecoderOutputBuffer dequeueOutputBuffer() throws DecoderException {
            if (failure != null) throw failure;
            return output.poll();
        }

        @Override
        public void flush() {
            ++generation;
            try {
                decodeWorker.submit(() -> {
                    if (handle != 0) close(handle);
                    handle = 0;
                }).get();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Interrupted while flushing IVTC", interrupted);
            } catch (ExecutionException error) {
                throw new IllegalStateException("Could not flush IVTC", error.getCause());
            }
            VideoDecoderOutputBuffer frame;
            while ((frame = output.poll()) != null) frame.release();
            failure = null;
            if (leasedInput != null) {
                inputs.add(leasedInput);
                leasedInput = null;
            }
        }

        @Override
        public void release() {
            flush();
            decodeWorker.shutdown();
        }

        private native long open();
        private native void close(long decoder);
        private native String decode(long decoder, ByteBuffer bytes, int offset, int length,
                long pts, boolean eos);
    }
}
