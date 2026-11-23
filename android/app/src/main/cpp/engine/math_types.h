#pragma once
#include <algorithm>
#include <cmath>
#include <cstdint>
#include <vector>

namespace hybridswap {

constexpr float kPi = 3.14159265358979323846f;
constexpr int ANCHOR_COUNT = 103;

inline float clampf(float v, float lo, float hi) {
    return v < lo ? lo : (v > hi ? hi : v);
}

inline uint8_t clampU8(float v) {
    int iv = static_cast<int>(std::lround(v));
    return static_cast<uint8_t>(iv < 0 ? 0 : (iv > 255 ? 255 : iv));
}

inline float smoothstep(float edge0, float edge1, float x) {
    float t = clampf((x - edge0) / std::max(1e-5f, edge1 - edge0), 0.0f, 1.0f);
    return t * t * (3.0f - 2.0f * t);
}

struct Vec2 {
    float x = 0.0f, y = 0.0f;
    Vec2 operator+(const Vec2& o) const { return {x + o.x, y + o.y}; }
    Vec2 operator-(const Vec2& o) const { return {x - o.x, y - o.y}; }
    Vec2 operator*(float s) const { return {x * s, y * s}; }
    float dot(const Vec2& o) const { return x * o.x + y * o.y; }
    float lengthSq() const { return x * x + y * y; }
    float length() const { return std::sqrt(lengthSq()); }
};

struct Vec3 {
    float x = 0.0f, y = 0.0f, z = 0.0f;
    Vec3 operator+(const Vec3& o) const { return {x + o.x, y + o.y, z + o.z}; }
    Vec3 operator-(const Vec3& o) const { return {x - o.x, y - o.y, z - o.z}; }
    Vec3 operator*(float s) const { return {x * s, y * s, z * s}; }
    float dot(const Vec3& o) const { return x * o.x + y * o.y + z * o.z; }
    Vec3 cross(const Vec3& o) const {
        return {y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x};
    }
    float lengthSq() const { return x * x + y * y + z * z; }
    float length() const { return std::sqrt(lengthSq()); }
    Vec3 normalized() const {
        float l = length();
        return l > 1e-6f ? Vec3{x / l, y / l, z / l} : Vec3{0.0f, 0.0f, 1.0f};
    }
};

struct Mat3 {
    float m[9] = {1,0,0, 0,1,0, 0,0,1};

    static Mat3 fromEulerXYZ(float rx, float ry, float rz) {
        float cx = std::cos(rx), sx = std::sin(rx);
        float cy = std::cos(ry), sy = std::sin(ry);
        float cz = std::cos(rz), sz = std::sin(rz);
        Mat3 r;
        r.m[0] = cy * cz;
        r.m[1] = -cy * sz;
        r.m[2] = sy;
        r.m[3] = sx * sy * cz + cx * sz;
        r.m[4] = -sx * sy * sz + cx * cz;
        r.m[5] = -sx * cy;
        r.m[6] = -cx * sy * cz + sx * sz;
        r.m[7] = cx * sy * sz + sx * cz;
        r.m[8] = cx * cy;
        return r;
    }

    Vec3 operator*(const Vec3& v) const {
        return {
            m[0]*v.x + m[1]*v.y + m[2]*v.z,
            m[3]*v.x + m[4]*v.y + m[5]*v.z,
            m[6]*v.x + m[7]*v.y + m[8]*v.z
        };
    }
};

struct ImageView {
    uint8_t* data = nullptr;
    int width = 0;
    int height = 0;
    int stride = 0;
    bool valid() const { return data != nullptr && width > 0 && height > 0; }
};

struct ImageBuffer {
    int width = 0;
    int height = 0;
    std::vector<uint8_t> pixels;

    void resize(int w, int h) {
        width = w;
        height = h;
        pixels.assign(static_cast<size_t>(w) * static_cast<size_t>(h) * 4u, 0);
    }

    ImageView view() {
        return {pixels.data(), width, height, width * 4};
    }

    bool valid() const { return width > 0 && height > 0 && pixels.size() >= static_cast<size_t>(width) * height * 4u; }
};

inline void sampleBilinearRGBA(const ImageView& img, float fx, float fy, float out[4]) {
    float x = clampf(fx, 0.0f, static_cast<float>(img.width - 1));
    float y = clampf(fy, 0.0f, static_cast<float>(img.height - 1));
    int x0 = static_cast<int>(x);
    int y0 = static_cast<int>(y);
    int x1 = std::min(x0 + 1, img.width - 1);
    int y1 = std::min(y0 + 1, img.height - 1);
    float tx = x - x0;
    float ty = y - y0;

    const uint8_t* p00 = img.data + y0 * img.stride + x0 * 4;
    const uint8_t* p10 = img.data + y0 * img.stride + x1 * 4;
    const uint8_t* p01 = img.data + y1 * img.stride + x0 * 4;
    const uint8_t* p11 = img.data + y1 * img.stride + x1 * 4;

    float w00 = (1.0f - tx) * (1.0f - ty);
    float w10 = tx * (1.0f - ty);
    float w01 = (1.0f - tx) * ty;
    float w11 = tx * ty;

    for (int c = 0; c < 4; ++c) {
        out[c] = p00[c] * w00 + p10[c] * w10 + p01[c] * w01 + p11[c] * w11;
    }
}

inline bool solveLinearSystem(int n, float* A, float* b, float* x) {
    std::vector<float> M(static_cast<size_t>(n) * (n + 1));
    for (int r = 0; r < n; ++r) {
        for (int c = 0; c < n; ++c) M[r * (n + 1) + c] = A[r * n + c];
        M[r * (n + 1) + n] = b[r];
    }
    for (int col = 0; col < n; ++col) {
        int piv = col;
        float maxV = std::fabs(M[col * (n + 1) + col]);
        for (int r = col + 1; r < n; ++r) {
            float v = std::fabs(M[r * (n + 1) + col]);
            if (v > maxV) { maxV = v; piv = r; }
        }
        if (maxV < 1e-8f) return false;
        if (piv != col) {
            for (int c = col; c <= n; ++c) std::swap(M[col * (n + 1) + c], M[piv * (n + 1) + c]);
        }
        float inv = 1.0f / M[col * (n + 1) + col];
        for (int c = col; c <= n; ++c) M[col * (n + 1) + c] *= inv;
        for (int r = 0; r < n; ++r) {
            if (r == col) continue;
            float f = M[r * (n + 1) + col];
            if (std::fabs(f) < 1e-9f) continue;
            for (int c = col; c <= n; ++c) M[r * (n + 1) + c] -= f * M[col * (n + 1) + c];
        }
    }
    for (int i = 0; i < n; ++i) x[i] = M[i * (n + 1) + n];
    return true;
}

} // namespace hybridswap
