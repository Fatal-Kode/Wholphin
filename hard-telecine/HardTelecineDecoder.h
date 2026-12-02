#pragma once

#include "FilmClock.h"

#include <functional>
#include <memory>

extern "C" {
#include <libavcodec/avcodec.h>
#include <libavfilter/avfilter.h>
}

namespace wholphin {

// For manually selected, clear MPEG-2 video with confirmed NTSC hard 3:2 cadence.
// Packet timestamps use packetTimeBase. The receiver borrows the picture for the call.
class HardTelecineDecoder {
public:
    using Receiver = std::function<void(const AVFrame&, AVRational)>;

    HardTelecineDecoder(const AVCodecParameters& parameters, AVRational packetTimeBase);
    void push(const AVPacket& packet, const Receiver& receiver);
    void finish(const Receiver& receiver);
    // Rebuild this decoder on seek to clear MPEG-2 references and the filter cycle.

private:
    struct CodecFree { void operator()(AVCodecContext* value) const; };
    struct FrameFree { void operator()(AVFrame* value) const; };
    struct GraphFree { void operator()(AVFilterGraph* value) const; };

    void drainDecoder(const Receiver& receiver);
    void drainFilters(const Receiver& receiver);
    void setupFilters(const AVFrame& picture);

    std::unique_ptr<AVCodecContext, CodecFree> decoder_;
    std::unique_ptr<AVFrame, FrameFree> decoded_;
    std::unique_ptr<AVFrame, FrameFree> filtered_;
    std::unique_ptr<AVFilterGraph, GraphFree> graph_;
    AVRational inputTimeBase_;
    AVFilterContext* source_ = nullptr;
    AVFilterContext* sink_ = nullptr;
    FilmClock filmClock_;
    bool finished_ = false;
};

} // namespace wholphin
