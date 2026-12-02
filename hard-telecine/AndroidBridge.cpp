#include "HardTelecineDecoder.h"

#include <android/native_window_jni.h>
#include <jni.h>
#include <cstring>
#include <stdexcept>

extern "C" {
#include <libswscale/swscale.h>
}

namespace {
struct Decoder {
    static AVCodecParameters parameters() {
        AVCodecParameters value{};
        value.codec_id = AV_CODEC_ID_MPEG2VIDEO;
        value.codec_type = AVMEDIA_TYPE_VIDEO;
        return value;
    }
    wholphin::HardTelecineDecoder core{parameters(), AVRational{1, 1000000}};
    SwsContext* scale = nullptr;
    ~Decoder() { sws_freeContext(scale); }
};
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_github_damontecres_wholphin_services_HardTelecineRenderer_00024IvtcDecoder_open(
    JNIEnv*, jobject) {
    try { return reinterpret_cast<jlong>(new Decoder()); }
    catch (...) { return 0; }
}

extern "C" JNIEXPORT void JNICALL
Java_com_github_damontecres_wholphin_services_HardTelecineRenderer_00024IvtcDecoder_close(
    JNIEnv*, jobject, jlong handle) {
    delete reinterpret_cast<Decoder*>(handle);
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_github_damontecres_wholphin_services_HardTelecineRenderer_00024IvtcDecoder_decode(
    JNIEnv* env, jobject owner, jlong handle, jobject data, jint offset, jint size,
    jlong pts, jboolean eos) {
    auto& decoder = *reinterpret_cast<Decoder*>(handle);
    const auto ownerClass = env->GetObjectClass(owner);
    const auto allocate = env->GetMethodID(ownerClass,
        "allocateFrame", "(JII)Ljava/nio/ByteBuffer;");
    if (!allocate) return nullptr;
    const auto publish = env->GetMethodID(ownerClass, "publishFrame", "()V");
    if (!publish) return nullptr;
    try {
        const auto receive = [&](const AVFrame& frame, AVRational timeBase) {
            if (frame.width <= 0 || frame.width > 720 || frame.height != 480 ||
                frame.pts == AV_NOPTS_VALUE) {
                throw std::runtime_error("Unexpected IVTC output geometry or timing");
            }
            // Media3's software video renderer reports output buffers as square pixels.
            // Fit the MPEG-2 display ratio inside the decoded dimensions.
            const auto sar = frame.sample_aspect_ratio;
            int width = frame.width;
            int height = frame.height;
            if (sar.num > 0 && sar.den > 0) {
                if (sar.num < sar.den) {
                    width = static_cast<int>(av_rescale(width, sar.num, sar.den));
                } else {
                    height = static_cast<int>(av_rescale(height, sar.den, sar.num));
                }
            }
            if (width <= 0 || height <= 0) throw std::runtime_error("Invalid MPEG-2 display aspect ratio");

            auto target = env->CallObjectMethod(owner, allocate,
                static_cast<jlong>(av_rescale_q(frame.pts, timeBase, AVRational{1, 1000000})),
                width, height);
            if (env->ExceptionCheck()) throw std::runtime_error("Could not allocate decoded frame");
            if (!target) return;
            auto* px = static_cast<uint8_t*>(env->GetDirectBufferAddress(target));
            env->DeleteLocalRef(target);
            decoder.scale = sws_getCachedContext(decoder.scale, frame.width, frame.height,
                static_cast<AVPixelFormat>(frame.format), width, height,
                AV_PIX_FMT_RGBA, SWS_BILINEAR, nullptr, nullptr, nullptr);
            if (!decoder.scale || !px) throw std::runtime_error("Could not allocate IVTC colour conversion");
            uint8_t* planes[] = {px, nullptr, nullptr, nullptr};
            int strides[] = {width * 4, 0, 0, 0};
            if (sws_scale(decoder.scale, frame.data, frame.linesize, 0, frame.height, planes, strides) != height) {
                throw std::runtime_error("IVTC colour conversion failed");
            }
            env->CallVoidMethod(owner, publish);
            if (env->ExceptionCheck()) throw std::runtime_error("Could not publish decoded frame");
        };

        if (eos) {
            decoder.core.finish(receive);
        } else if (size > 0) {
            auto* bytes = static_cast<const uint8_t*>(env->GetDirectBufferAddress(data));
            if (!bytes || offset < 0 || static_cast<jlong>(offset) + size > env->GetDirectBufferCapacity(data)) {
                throw std::runtime_error("Invalid MPEG-2 packet buffer");
            }
            AVPacket packet{};
            if (av_new_packet(&packet, size) < 0) throw std::bad_alloc();
            std::memcpy(packet.data, bytes + offset, size);
            packet.pts = pts;
            try { decoder.core.push(packet, receive); }
            catch (...) { av_packet_unref(&packet); throw; }
            av_packet_unref(&packet);
        }
        return nullptr;
    } catch (const std::exception& error) {
        return env->ExceptionCheck() ? nullptr : env->NewStringUTF(error.what());
    }
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_github_damontecres_wholphin_services_HardTelecineRenderer_present(
    JNIEnv* env, jclass, jobject surface, jobject pixels, jint width, jint height) {
    auto* window = ANativeWindow_fromSurface(env, surface);
    auto* source = static_cast<const uint8_t*>(env->GetDirectBufferAddress(pixels));
    if (!window || !source) {
        if (window) ANativeWindow_release(window);
        return false;
    }
    ANativeWindow_Buffer buffer{};
    bool success = false;
    const bool geometryMatches = ANativeWindow_getWidth(window) == width &&
        ANativeWindow_getHeight(window) == height &&
        ANativeWindow_getFormat(window) == WINDOW_FORMAT_RGBA_8888;
    if ((geometryMatches ||
        ANativeWindow_setBuffersGeometry(window, width, height, WINDOW_FORMAT_RGBA_8888) == 0) &&
        ANativeWindow_lock(window, &buffer, nullptr) == 0) {
        if (buffer.width == width && buffer.height == height && buffer.stride >= width) {
            auto* destination = static_cast<uint8_t*>(buffer.bits);
            for (int row = 0; row < height; row++) {
                std::memcpy(destination + row * buffer.stride * 4, source + row * width * 4, width * 4);
            }
            success = true;
        }
        success = ANativeWindow_unlockAndPost(window) == 0 && success;
    }
    ANativeWindow_release(window);
    return success;
}
