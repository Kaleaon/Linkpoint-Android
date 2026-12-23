#ifndef LINKPOINT_NATIVE_BENCHMARK_JSON_H_
#define LINKPOINT_NATIVE_BENCHMARK_JSON_H_

#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <ctime>
#include <filesystem>
#include <fstream>
#include <iomanip>
#include <iostream>
#include <sstream>
#include <string>
#include <vector>

namespace linkpoint::bench {

struct BenchmarkCaseResult {
    std::string suite;
    std::string metric;
    std::string unit = "ms";
    std::string direction = "lower_is_better";
    size_t sample_count = 0;
    double median = 0.0;
    double p05 = 0.0;
    double p95 = 0.0;
    double min_val = 0.0;
    double max_val = 0.0;
};

class Blackhole {
  public:
    void consume(uint64_t value) {
        acc_ = (acc_ * 6364136223846793005ULL) ^ (value + 0x9E3779B97F4A7C15ULL);
        ++count_;
        sink_ = acc_;
    }

    uint64_t flush() const { return sink_; }
    uint64_t count() const { return count_; }

  private:
    uint64_t acc_ = 0x243F6A8885A308D3ULL;
    uint64_t count_ = 0;
    volatile uint64_t sink_ = 0;
};

inline std::string env_or_default(const char* primary, const char* fallback, const char* def) {
    if (primary != nullptr) {
        const char* v = std::getenv(primary);
        if (v != nullptr && v[0] != '\0') return std::string(v);
    }
    if (fallback != nullptr) {
        const char* v = std::getenv(fallback);
        if (v != nullptr && v[0] != '\0') return std::string(v);
    }
    return std::string(def);
}

inline std::string utc_timestamp_iso8601() {
    const std::time_t now = std::time(nullptr);
    std::tm utc_tm{};
#if defined(_WIN32)
    gmtime_s(&utc_tm, &now);
#else
    gmtime_r(&now, &utc_tm);
#endif
    char buf[32];
    std::strftime(buf, sizeof(buf), "%Y-%m-%dT%H:%M:%SZ", &utc_tm);
    return std::string(buf);
}

inline std::string json_escape(const std::string& value) {
    std::string out;
    out.reserve(value.size() + 2);
    out.push_back('"');
    for (unsigned char ch : value) {
        switch (ch) {
            case '\\': out += "\\\\"; break;
            case '"': out += "\\\""; break;
            case '\b': out += "\\b"; break;
            case '\f': out += "\\f"; break;
            case '\n': out += "\\n"; break;
            case '\r': out += "\\r"; break;
            case '\t': out += "\\t"; break;
            default:
                if (ch < 0x20) {
                    char hex[8];
                    std::snprintf(hex, sizeof(hex), "\\u%04x", static_cast<unsigned int>(ch));
                    out += hex;
                } else {
                    out.push_back(static_cast<char>(ch));
                }
                break;
        }
    }
    out.push_back('"');
    return out;
}

inline std::string format_double(double v) {
    if (!std::isfinite(v)) return "0.000000";
    char buf[64];
    std::snprintf(buf, sizeof(buf), "%.6f", v);
    return std::string(buf);
}

inline BenchmarkCaseResult summarize_nanos(
    const std::string& suite,
    const std::string& metric,
    const std::vector<int64_t>& samples_ns,
    double scale_divisor = 1000000.0,
    const std::string& unit = "ms") {
    std::vector<double> sorted;
    sorted.reserve(samples_ns.size());
    for (int64_t ns : samples_ns) {
        sorted.push_back(static_cast<double>(ns) / scale_divisor);
    }
    std::sort(sorted.begin(), sorted.end());

    const size_t n = sorted.size();
    double median = 0.0;
    if (n > 0) {
        if ((n & 1u) == 1u) {
            median = sorted[n / 2];
        } else {
            median = (sorted[n / 2 - 1] + sorted[n / 2]) * 0.5;
        }
    }
    size_t p05_idx = 0;
    size_t p95_idx = 0;
    if (n > 0) {
        const size_t p05_rank = static_cast<size_t>(std::ceil(0.05 * static_cast<double>(n)));
        p05_idx = (p05_rank > 0 && p05_rank <= n) ? (p05_rank - 1) : 0;
        const size_t rank = static_cast<size_t>(std::ceil(0.95 * static_cast<double>(n)));
        p95_idx = (rank > 0 && rank <= n) ? (rank - 1) : (n - 1);
    }

    BenchmarkCaseResult res;
    res.suite = suite;
    res.metric = metric;
    res.unit = unit;
    res.direction = "lower_is_better";
    res.sample_count = n;
    res.median = median;
    res.p05 = n > 0 ? sorted[p05_idx] : 0.0;
    res.p95 = n > 0 ? sorted[p95_idx] : 0.0;
    res.min_val = n > 0 ? sorted.front() : 0.0;
    res.max_val = n > 0 ? sorted.back() : 0.0;
    return res;
}

inline bool write_suite_report_json(
    const std::filesystem::path& output_path,
    const std::string& suite,
    const std::vector<BenchmarkCaseResult>& cases) {
    if (output_path.has_parent_path()) {
        std::filesystem::create_directories(output_path.parent_path());
    }
    const std::string sha = env_or_default("LINKPOINT_BENCHMARK_COMMIT_SHA", "GITHUB_SHA", "local");
    const std::string ref = env_or_default("LINKPOINT_BENCHMARK_COMMIT_REF", "GITHUB_REF_NAME", "local");
    const std::string ts = utc_timestamp_iso8601();

    auto format_commit = [&](const std::string& indent) -> std::string {
        std::ostringstream oss;
        oss << "{\n"
            << indent << "  \"sha\": " << json_escape(sha) << ",\n"
            << indent << "  \"ref\": " << json_escape(ref) << ",\n"
            << indent << "  \"timestampUtc\": " << json_escape(ts) << "\n"
            << indent << "}";
        return oss.str();
    };

    std::ofstream out(output_path, std::ios::binary | std::ios::trunc);
    if (!out) {
        std::cerr << "FAIL: unable to open benchmark JSON report path: " << output_path << "\n";
        return false;
    }

    out << "{\n"
        << "  \"schemaVersion\": 1,\n"
        << "  \"suite\": " << json_escape(suite) << ",\n"
        << "  \"commit\": " << format_commit("  ") << ",\n"
        << "  \"cases\": [\n";
    for (size_t i = 0; i < cases.size(); ++i) {
        const auto& c = cases[i];
        out << "    {\n"
            << "      \"suite\": " << json_escape(c.suite) << ",\n"
            << "      \"metric\": " << json_escape(c.metric) << ",\n"
            << "      \"unit\": " << json_escape(c.unit) << ",\n"
            << "      \"direction\": " << json_escape(c.direction) << ",\n"
            << "      \"sampleCount\": " << c.sample_count << ",\n"
            << "      \"median\": " << format_double(c.median) << ",\n"
            << "      \"p05\": " << format_double(c.p05) << ",\n"
            << "      \"p95\": " << format_double(c.p95) << ",\n"
            << "      \"min\": " << format_double(c.min_val) << ",\n"
            << "      \"max\": " << format_double(c.max_val) << ",\n"
            << "      \"commit\": " << format_commit("      ") << "\n"
            << "    }";
        if (i + 1 < cases.size()) {
            out << ",";
        }
        out << "\n";
    }
    out << "  ]\n"
        << "}\n";
    out.flush();
    return static_cast<bool>(out);
}

}  // namespace linkpoint::bench

#endif  // LINKPOINT_NATIVE_BENCHMARK_JSON_H_
