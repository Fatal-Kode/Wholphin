#pragma once

#include <cstdint>
#include <optional>

namespace wholphin {
class FilmClock {
public:
    // Return a monotonic 24000/1001 timeline, restarting at a source
    // discontinuity larger than one film frame.
    std::optional<int64_t> next(std::optional<int64_t> sourceUs, int64_t filteredUs) {
        constexpr int64_t numerator = 1001LL * 1000000;
        constexpr int64_t denominator = 24000;
        constexpr int64_t frameUs = (numerator + denominator / 2) / denominator;
        auto expected = lastUs_
            ? anchorUs_ + (count_ * numerator + denominator / 2) / denominator
            : sourceUs.value_or(filteredUs);
        if (!lastUs_ || (sourceUs &&
            (awaitingSource_ || *sourceUs > expected + frameUs || *sourceUs < expected - frameUs))) {
            expected = sourceUs.value_or(filteredUs);
            // A backwards splice can overlap pictures already displayed.
            if (lastUs_ && expected <= *lastUs_) {
                awaitingSource_ = true;
                return std::nullopt;
            }
            awaitingSource_ = false;
            anchorUs_ = expected;
            count_ = 0;
        }
        lastUs_ = expected;
        ++count_;
        return expected;
    }

private:
    int64_t anchorUs_ = 0;
    int64_t count_ = 0;
    std::optional<int64_t> lastUs_;
    bool awaitingSource_ = false;
};
} // namespace wholphin
