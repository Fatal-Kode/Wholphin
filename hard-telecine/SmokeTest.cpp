#include "HardTelecineDecoder.h"

#include <iostream>
#include <memory>
#include <stdexcept>

extern "C" {
#include <libavformat/avformat.h>
}

int main(int argc, char** argv) {
    if (argc != 2) return 2;
    try {
        AVFormatContext* input = nullptr;
        if (avformat_open_input(&input, argv[1], nullptr, nullptr) < 0) return 2;
        const auto close = [](AVFormatContext* value) { avformat_close_input(&value); };
        const std::unique_ptr<AVFormatContext, decltype(close)> file(input, close);
        if (avformat_find_stream_info(file.get(), nullptr) < 0) return 2;
        const int video = av_find_best_stream(file.get(), AVMEDIA_TYPE_VIDEO, -1, -1, nullptr, 0);
        if (video < 0) return 2;
        const AVStream* stream = file->streams[video];
        const auto release = [](AVPacket* value) { av_packet_free(&value); };
        const std::unique_ptr<AVPacket, decltype(release)> packet(av_packet_alloc(), release);
        if (!packet) return 2;

        wholphin::HardTelecineDecoder decoder(*stream->codecpar, stream->time_base);
        int count = 0;
        int64_t previous = AV_NOPTS_VALUE;
        auto receive = [&](const AVFrame& frame, AVRational timeBase) {
            if (frame.pts == AV_NOPTS_VALUE) throw std::runtime_error("Missing output timestamp");
            const auto pts = av_rescale_q(frame.pts, timeBase, AVRational{1, 1000000});
            if (previous != AV_NOPTS_VALUE && (pts - previous < 40000 || pts - previous > 43500)) {
                throw std::runtime_error("Output is not paced at 23.976 fps");
            }
            previous = pts;
            ++count;
        };

        while (av_read_frame(file.get(), packet.get()) >= 0) {
            if (packet->stream_index == video) decoder.push(*packet, receive);
            av_packet_unref(packet.get());
        }
        decoder.finish(receive);
        std::cout << count << " film pictures\n";
        return count == 96 ? 0 : 1;
    } catch (const std::exception& error) {
        std::cerr << error.what() << '\n';
        return 1;
    }
}
