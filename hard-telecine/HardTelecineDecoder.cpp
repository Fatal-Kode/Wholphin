#include "HardTelecineDecoder.h"

#include <cerrno>
#include <cstdio>
#include <cstdlib>
#include <stdexcept>
#include <string>

extern "C" {
#include <libavfilter/buffersink.h>
#include <libavfilter/buffersrc.h>
#include <libavutil/dict.h>
#include <libavutil/error.h>
}

namespace wholphin {
namespace {
constexpr AVRational kNtscRate{30000, 1001};
constexpr AVRational kFilmRate{24000, 1001};
constexpr AVRational kMicroseconds{1, 1000000};
constexpr char kSourcePts[] = "wholphin.source_pts_us";
constexpr char kFilters[] = "fieldmatch,decimate";

void check(int code, const char* operation) {
    if (code >= 0) return;
    char message[AV_ERROR_MAX_STRING_SIZE]{};
    av_strerror(code, message, sizeof(message));
    throw std::runtime_error(std::string(operation) + ": " + message);
}

struct InOutFree {
    void operator()(AVFilterInOut* value) const { avfilter_inout_free(&value); }
};
} // namespace

void HardTelecineDecoder::CodecFree::operator()(AVCodecContext* value) const {
    avcodec_free_context(&value);
}
void HardTelecineDecoder::FrameFree::operator()(AVFrame* value) const {
    av_frame_free(&value);
}
void HardTelecineDecoder::GraphFree::operator()(AVFilterGraph* value) const {
    avfilter_graph_free(&value);
}

HardTelecineDecoder::HardTelecineDecoder(const AVCodecParameters& parameters, AVRational packetTimeBase)
    : decoded_(av_frame_alloc()), filtered_(av_frame_alloc()), inputTimeBase_(packetTimeBase) {
    if (parameters.codec_id != AV_CODEC_ID_MPEG2VIDEO ||
        packetTimeBase.num <= 0 || packetTimeBase.den <= 0) {
        throw std::invalid_argument("Expected MPEG-2 packets with a valid time base");
    }

    const AVCodec* codec = avcodec_find_decoder(AV_CODEC_ID_MPEG2VIDEO);
    if (!codec) throw std::runtime_error("MPEG-2 decoder unavailable");
    decoder_.reset(avcodec_alloc_context3(codec));
    if (!decoder_ || !decoded_ || !filtered_) throw std::bad_alloc();
    check(avcodec_parameters_to_context(decoder_.get(), &parameters), "Configure MPEG-2 decoder");
    decoder_->pkt_timebase = inputTimeBase_;
    check(avcodec_open2(decoder_.get(), codec, nullptr), "Open MPEG-2 decoder");
}

void HardTelecineDecoder::push(const AVPacket& packet, const Receiver& receiver) {
    if (finished_) throw std::logic_error("Decoder already drained");
    check(avcodec_send_packet(decoder_.get(), &packet), "Send MPEG-2 packet");
    drainDecoder(receiver);
}

void HardTelecineDecoder::finish(const Receiver& receiver) {
    if (finished_) return;
    finished_ = true;
    check(avcodec_send_packet(decoder_.get(), nullptr), "Flush MPEG-2 decoder");
    drainDecoder(receiver);
    if (source_) {
        check(av_buffersrc_add_frame_flags(source_, nullptr, 0), "Flush IVTC filters");
        drainFilters(receiver);
    }
}

void HardTelecineDecoder::drainDecoder(const Receiver& receiver) {
    while (true) {
        const int result = avcodec_receive_frame(decoder_.get(), decoded_.get());
        if (result == AVERROR(EAGAIN) || result == AVERROR_EOF) return;
        check(result, "Decode MPEG-2 picture");
        if (!source_) setupFilters(*decoded_);
        decoded_->pts = decoded_->best_effort_timestamp;
        if (decoded_->pts == AV_NOPTS_VALUE) throw std::runtime_error("MPEG-2 picture lacks a timestamp");
        const auto sourceUs = av_rescale_q(decoded_->pts, inputTimeBase_, kMicroseconds);
        check(av_dict_set_int(&decoded_->metadata, kSourcePts, sourceUs, 0),
            "Store original picture timestamp");
        check(av_buffersrc_add_frame_flags(source_, decoded_.get(), 0), "Queue decoded picture");
        drainFilters(receiver);
    }
}

void HardTelecineDecoder::drainFilters(const Receiver& receiver) {
    while (true) {
        const int result = av_buffersink_get_frame(sink_, filtered_.get());
        if (result == AVERROR(EAGAIN) || result == AVERROR_EOF) return;
        check(result, "Read reconstructed film picture");
        if (filtered_->pts == AV_NOPTS_VALUE) throw std::runtime_error("IVTC picture lacks a timestamp");
        const auto* sourcePts = av_dict_get(filtered_->metadata, kSourcePts, nullptr, 0);
        const auto sourceUs = sourcePts
            ? std::optional<int64_t>{std::strtoll(sourcePts->value, nullptr, 10)}
            : std::nullopt;
        const auto filteredUs = av_rescale_q(filtered_->pts, av_buffersink_get_time_base(sink_), kMicroseconds);
        if (const auto presentationUs = filmClock_.next(sourceUs, filteredUs)) {
            filtered_->pts = *presentationUs;
            receiver(*filtered_, kMicroseconds);
        }
        av_frame_unref(filtered_.get());
    }
}

void HardTelecineDecoder::setupFilters(const AVFrame& picture) {
    graph_.reset(avfilter_graph_alloc());
    if (!graph_) throw std::bad_alloc();
    graph_->nb_threads = 1;

    const AVFilter* buffer = avfilter_get_by_name("buffer");
    const AVFilter* sink = avfilter_get_by_name("buffersink");
    if (!buffer || !sink) throw std::runtime_error("FFmpeg buffer filters unavailable");
    const AVRational sar = picture.sample_aspect_ratio.num > 0 && picture.sample_aspect_ratio.den > 0
        ? picture.sample_aspect_ratio : AVRational{1, 1};
    char args[256]{};
    std::snprintf(args, sizeof(args),
        "video_size=%dx%d:pix_fmt=%d:time_base=%d/%d:pixel_aspect=%d/%d:frame_rate=%d/%d",
        picture.width, picture.height, picture.format, inputTimeBase_.num, inputTimeBase_.den,
        sar.num, sar.den, kNtscRate.num, kNtscRate.den);

    check(avfilter_graph_create_filter(&source_, buffer, "input", args, nullptr, graph_.get()), "Open filter input");
    check(avfilter_graph_create_filter(&sink_, sink, "output", nullptr, nullptr, graph_.get()), "Open filter output");
    std::unique_ptr<AVFilterInOut, InOutFree> from(avfilter_inout_alloc()), to(avfilter_inout_alloc());
    if (!from || !to) throw std::bad_alloc();
    from->name = av_strdup("in");
    from->filter_ctx = source_;
    to->name = av_strdup("out");
    to->filter_ctx = sink_;
    if (!from->name || !to->name) throw std::bad_alloc();

    auto* inputs = to.release();
    auto* outputs = from.release();
    const int result = avfilter_graph_parse_ptr(graph_.get(), kFilters, &inputs, &outputs, nullptr);
    to.reset(inputs);
    from.reset(outputs);
    check(result, "Connect hard IVTC filter chain");
    check(avfilter_graph_config(graph_.get(), nullptr), "Configure IVTC filters");
    if (av_cmp_q(av_buffersink_get_frame_rate(sink_), kFilmRate) != 0) {
        throw std::runtime_error("Unexpected IVTC output frame rate");
    }
}

} // namespace wholphin
