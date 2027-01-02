// SPDX-License-Identifier: BSD-3-Clause
#include "t9_neural_rescorer.h"
#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <limits>
#include <new>
#include <stdexcept>
#include <utility>
#if defined(_WIN32)
#ifndef NOMINMAX
#define NOMINMAX
#endif
#include <windows.h>
#else
#include <cerrno>
#include <fcntl.h>
#include <sys/stat.h>
#include <unistd.h>
#endif
#if defined(__aarch64__)
#include <arm_neon.h>
#if defined(__ANDROID__) || defined(__linux__)
#include <sys/auxv.h>
#endif
#endif
namespace rime {
namespace {
int inspection_pool = 0;
uint32_t U32(const uint8_t* p) {
  return uint32_t(p[0]) | uint32_t(p[1]) << 8 | uint32_t(p[2]) << 16 | uint32_t(p[3]) << 24;
}
float F32(const uint8_t* p) { uint32_t u = U32(p); float f; std::memcpy(&f, &u, 4); return f; }
uint32_t CRC(const uint8_t* p, size_t n) {
  uint32_t c = ~0u;
  for (size_t i = 0; i < n; ++i) {
    c ^= p[i];
    for (int b = 0; b < 8; ++b) c = (c >> 1) ^ (0xedb88320u & (0u - (c & 1)));
  }
  return ~c;
}
std::vector<uint32_t> Decode(const std::string& s) {
  std::vector<uint32_t> out;
  for (size_t i = 0; i < s.size();) {
    uint8_t b = uint8_t(s[i++]); uint32_t c; int n;
    if (b < 128) { c = b; n = 0; }
    else if (b >= 0xc2 && b <= 0xdf) { c = b & 31; n = 1; }
    else if (b >= 0xe0 && b <= 0xef) { c = b & 15; n = 2; }
    else if (b >= 0xf0 && b <= 0xf4) { c = b & 7; n = 3; }
    else throw std::runtime_error("utf8");
    if (i + n > s.size()) throw std::runtime_error("utf8");
    for (int j = 0; j < n; ++j) {
      b = uint8_t(s[i++]); if ((b & 0xc0) != 0x80) throw std::runtime_error("utf8");
      c = (c << 6) | (b & 63);
    }
    if ((n == 1 && c < 128) || (n == 2 && c < 2048) || (n == 3 && c < 65536) ||
        c > 0x10ffff || (c >= 0xd800 && c <= 0xdfff)) throw std::runtime_error("utf8");
    out.push_back(c);
  }
  return out;
}
#if defined(__aarch64__)
bool CpuSupportsArmDotProd() {
#if defined(__APPLE__) || defined(__ARM_FEATURE_DOTPROD)
  return true;
#elif defined(__ANDROID__) || defined(__linux__)
  static const bool kSupported = (::getauxval(AT_HWCAP) & (1UL << 20)) != 0;
  return kSupported;
#else
  return false;
#endif
}

__attribute__((target("dotprod")))
int32_t DotDotProd(const int8_t* a, const int8_t* b, int n) {
  int i = 0;
  int32x4_t acc = vdupq_n_s32(0);
  int32x4_t acc1 = acc, acc2 = acc, acc3 = acc;
  for (; i + 64 <= n; i += 64) {
    acc = vdotq_s32(acc, vld1q_s8(a + i), vld1q_s8(b + i));
    acc1 = vdotq_s32(acc1, vld1q_s8(a + i + 16), vld1q_s8(b + i + 16));
    acc2 = vdotq_s32(acc2, vld1q_s8(a + i + 32), vld1q_s8(b + i + 32));
    acc3 = vdotq_s32(acc3, vld1q_s8(a + i + 48), vld1q_s8(b + i + 48));
  }
  acc = vaddq_s32(vaddq_s32(acc, acc1), vaddq_s32(acc2, acc3));
  for (; i + 16 <= n; i += 16) {
    acc = vdotq_s32(acc, vld1q_s8(a + i), vld1q_s8(b + i));
  }
  int32_t sum = vaddvq_s32(acc);
  for (; i < n; ++i) sum += int32_t(a[i]) * b[i];
  return sum;
}
#endif

int32_t Dot(const int8_t* a, const int8_t* b, int n) {
#if defined(__aarch64__)
  if (CpuSupportsArmDotProd()) {
    return DotDotProd(a, b, n);
  }
  int i = 0;
  int32x4_t acc = vdupq_n_s32(0);
  for (; i + 16 <= n; i += 16) {
    auto x = vld1q_s8(a + i), y = vld1q_s8(b + i);
    acc = vaddq_s32(acc, vpaddlq_s16(vmull_s8(vget_low_s8(x), vget_low_s8(y))));
    acc = vaddq_s32(acc, vpaddlq_s16(vmull_s8(vget_high_s8(x), vget_high_s8(y))));
  }
  int32_t sum = vaddvq_s32(acc);
  for (; i < n; ++i) sum += int32_t(a[i]) * b[i];
  return sum;
#else
  int32_t sum = 0;
  for (int i = 0; i < n; ++i) sum += int32_t(a[i]) * b[i];
  return sum;
#endif
}
float ActivationScale(float peak) {
  // A valid file may contain subnormal float weights. Do not let dividing
  // their activations by 127 underflow to zero before integer conversion.
  return peak == 0 ? 1.0f : std::max(peak / 127.0f, std::numeric_limits<float>::min());
}
struct Matrix {
  int rows, cols; const int8_t* w; const float* scales;

#if defined(__aarch64__)
  __attribute__((target("dotprod")))
  void GemmFlatDotProd(const int8_t* q, const float* scales_x, int batch, float* out) const {
    int r = 0;
    for (; r + 4 <= rows; r += 4) {
      const int8_t* w0 = w + size_t(r) * cols;
      const int8_t* w1 = w0 + cols;
      const int8_t* w2 = w1 + cols;
      const int8_t* w3 = w2 + cols;
      const float sr0 = scales[r], sr1 = scales[r + 1], sr2 = scales[r + 2], sr3 = scales[r + 3];
      int n = 0;
      for (; n + 4 <= batch; n += 4) {
        const int8_t* q0 = q + size_t(n) * cols;
        const int8_t* q1 = q0 + cols;
        const int8_t* q2 = q1 + cols;
        const int8_t* q3 = q2 + cols;
        int32x4_t a00 = vdupq_n_s32(0), a01 = a00, a02 = a00, a03 = a00;
        int32x4_t a10 = a00, a11 = a00, a12 = a00, a13 = a00;
        int32x4_t a20 = a00, a21 = a00, a22 = a00, a23 = a00;
        int32x4_t a30 = a00, a31 = a00, a32 = a00, a33 = a00;
        int i = 0;
        for (; i + 16 <= cols; i += 16) {
          int8x16_t vw0 = vld1q_s8(w0 + i), vw1 = vld1q_s8(w1 + i);
          int8x16_t vw2 = vld1q_s8(w2 + i), vw3 = vld1q_s8(w3 + i);
          int8x16_t vq0 = vld1q_s8(q0 + i), vq1 = vld1q_s8(q1 + i);
          int8x16_t vq2 = vld1q_s8(q2 + i), vq3 = vld1q_s8(q3 + i);
          a00 = vdotq_s32(a00, vw0, vq0); a01 = vdotq_s32(a01, vw0, vq1);
          a02 = vdotq_s32(a02, vw0, vq2); a03 = vdotq_s32(a03, vw0, vq3);
          a10 = vdotq_s32(a10, vw1, vq0); a11 = vdotq_s32(a11, vw1, vq1);
          a12 = vdotq_s32(a12, vw1, vq2); a13 = vdotq_s32(a13, vw1, vq3);
          a20 = vdotq_s32(a20, vw2, vq0); a21 = vdotq_s32(a21, vw2, vq1);
          a22 = vdotq_s32(a22, vw2, vq2); a23 = vdotq_s32(a23, vw2, vq3);
          a30 = vdotq_s32(a30, vw3, vq0); a31 = vdotq_s32(a31, vw3, vq1);
          a32 = vdotq_s32(a32, vw3, vq2); a33 = vdotq_s32(a33, vw3, vq3);
        }
        int32_t s00 = vaddvq_s32(a00), s01 = vaddvq_s32(a01), s02 = vaddvq_s32(a02), s03 = vaddvq_s32(a03);
        int32_t s10 = vaddvq_s32(a10), s11 = vaddvq_s32(a11), s12 = vaddvq_s32(a12), s13 = vaddvq_s32(a13);
        int32_t s20 = vaddvq_s32(a20), s21 = vaddvq_s32(a21), s22 = vaddvq_s32(a22), s23 = vaddvq_s32(a23);
        int32_t s30 = vaddvq_s32(a30), s31 = vaddvq_s32(a31), s32 = vaddvq_s32(a32), s33 = vaddvq_s32(a33);
        for (; i < cols; ++i) {
          s00 += int32_t(w0[i]) * q0[i]; s01 += int32_t(w0[i]) * q1[i]; s02 += int32_t(w0[i]) * q2[i]; s03 += int32_t(w0[i]) * q3[i];
          s10 += int32_t(w1[i]) * q0[i]; s11 += int32_t(w1[i]) * q1[i]; s12 += int32_t(w1[i]) * q2[i]; s13 += int32_t(w1[i]) * q3[i];
          s20 += int32_t(w2[i]) * q0[i]; s21 += int32_t(w2[i]) * q1[i]; s22 += int32_t(w2[i]) * q2[i]; s23 += int32_t(w2[i]) * q3[i];
          s30 += int32_t(w3[i]) * q0[i]; s31 += int32_t(w3[i]) * q1[i]; s32 += int32_t(w3[i]) * q2[i]; s33 += int32_t(w3[i]) * q3[i];
        }
        const float sx0 = scales_x[n], sx1 = scales_x[n + 1], sx2 = scales_x[n + 2], sx3 = scales_x[n + 3];
        out[size_t(n) * rows + r] = float(s00) * sx0 * sr0;
        out[size_t(n) * rows + r + 1] = float(s10) * sx0 * sr1;
        out[size_t(n) * rows + r + 2] = float(s20) * sx0 * sr2;
        out[size_t(n) * rows + r + 3] = float(s30) * sx0 * sr3;
        out[size_t(n + 1) * rows + r] = float(s01) * sx1 * sr0;
        out[size_t(n + 1) * rows + r + 1] = float(s11) * sx1 * sr1;
        out[size_t(n + 1) * rows + r + 2] = float(s21) * sx1 * sr2;
        out[size_t(n + 1) * rows + r + 3] = float(s31) * sx1 * sr3;
        out[size_t(n + 2) * rows + r] = float(s02) * sx2 * sr0;
        out[size_t(n + 2) * rows + r + 1] = float(s12) * sx2 * sr1;
        out[size_t(n + 2) * rows + r + 2] = float(s22) * sx2 * sr2;
        out[size_t(n + 2) * rows + r + 3] = float(s32) * sx2 * sr3;
        out[size_t(n + 3) * rows + r] = float(s03) * sx3 * sr0;
        out[size_t(n + 3) * rows + r + 1] = float(s13) * sx3 * sr1;
        out[size_t(n + 3) * rows + r + 2] = float(s23) * sx3 * sr2;
        out[size_t(n + 3) * rows + r + 3] = float(s33) * sx3 * sr3;
      }
      for (; n < batch; ++n) {
        const int8_t* qn = q + size_t(n) * cols;
        const float sx = scales_x[n];
        out[size_t(n) * rows + r] = float(DotDotProd(w0, qn, cols)) * sx * sr0;
        out[size_t(n) * rows + r + 1] = float(DotDotProd(w1, qn, cols)) * sx * sr1;
        out[size_t(n) * rows + r + 2] = float(DotDotProd(w2, qn, cols)) * sx * sr2;
        out[size_t(n) * rows + r + 3] = float(DotDotProd(w3, qn, cols)) * sx * sr3;
      }
    }
    for (; r < rows; ++r) {
      const int8_t* wr = w + size_t(r) * cols;
      const float sr = scales[r];
      for (int n = 0; n < batch; ++n) {
        out[size_t(n) * rows + r] = float(DotDotProd(wr, q + size_t(n) * cols, cols)) * scales_x[n] * sr;
      }
    }
  }
#endif

  void GemmFlat(const int8_t* q, const float* scales_x, int batch, float* out) const {
#if defined(__aarch64__)
    if (CpuSupportsArmDotProd()) {
      GemmFlatDotProd(q, scales_x, batch, out);
      return;
    }
#endif
    for (int r = 0; r < rows; ++r) {
      const int8_t* wr = w + size_t(r) * cols;
      const float sr = scales[r];
      for (int n = 0; n < batch; ++n) {
        out[size_t(n) * rows + r] = float(Dot(wr, q + size_t(n) * cols, cols)) * scales_x[n] * sr;
      }
    }
  }

  void ApplyFlat(const float* xs, int batch, float* out, std::vector<int8_t>* q_buf, std::vector<float>* scales_buf) const {
    q_buf->resize(size_t(batch) * cols);
    scales_buf->resize(size_t(batch));
    for (int n = 0; n < batch; ++n) {
      const float* xn = xs + size_t(n) * cols;
      float peak = 0;
      for (int j = 0; j < cols; ++j) {
        float x = xn[j];
        if (!std::isfinite(x)) throw std::runtime_error("activation");
        peak = std::max(peak, std::abs(x));
      }
      float scale = ActivationScale(peak);
      (*scales_buf)[n] = scale;
      int8_t* qn = q_buf->data() + size_t(n) * cols;
      for (int j = 0; j < cols; ++j) qn[j] = int8_t(std::round(xn[j] / scale));
    }
    GemmFlat(q_buf->data(), scales_buf->data(), batch, out);
  }
};
void NormInto(const float* x, const float* w, int n, float* out) {
  float sum = 0;
  for (int i = 0; i < n; ++i) sum += x[i] * x[i];
  float factor = 1.0f / std::sqrt(sum / float(n) + 1e-5f);
  for (int i = 0; i < n; ++i) out[i] = x[i] * (factor * w[i]);
}
void AddInPlace(float* x, const float* y, int n) {
  for (int i = 0; i < n; ++i) x[i] += y[i];
}
void RopePrecomputed(float* x, int heads, int hd, const float* cos_row, const float* sin_row) {
  const int half = hd / 2;
  for (int h = 0; h < heads; ++h) {
    float* xh = x + h * hd;
    for (int p = 0; p < half; ++p) {
      float c = cos_row[p], s = sin_row[p];
      float a = xh[2 * p], b = xh[2 * p + 1];
      xh[2 * p] = a * c - b * s;
      xh[2 * p + 1] = a * s + b * c;
    }
  }
}
}
struct T9NeuralRescorer::Model {
  uint8_t* owned = nullptr; const uint8_t* data = nullptr; size_t size = 0;
  int v=0,d=0,l=0,h=0,f=0,seq=0; float theta=0,lm=0,len=0,lmt9=0,lent9=0;
  const uint32_t* vocab=nullptr;
  Matrix emb{}; const float* final_norm=nullptr;
  struct Layer { const float *attn, *ffn; Matrix q,k,v,o,gate,up,down; };
  std::vector<Layer> layers;
  std::vector<float> rope_cos, rope_sin;
  // Bounded LRU KV arena (up to 960 nodes ~9.4 MiB on 4x320 LT, 512 nodes
  // ~16.0 MiB on 8x512 Plus), plus quantized normalized output state.
  struct CacheNode {
    int token, parent, depth;
    uint64_t last_step = 0;
    std::vector<std::vector<float>> keys, values;
    std::vector<float> hidden;
    std::vector<int8_t> output;
    float output_scale=1;
    double logz=0;
  };
  mutable std::vector<CacheNode> cache;
  mutable size_t computed=0;
  mutable uint64_t step=0;
  mutable std::vector<float> norms_flat, q_flat, k_flat, v_flat, attn_flat, proj_flat, gate_flat, up_flat, logits_flat;
  mutable std::vector<int8_t> q_buf;
  mutable std::vector<float> scales_buf;
  mutable std::vector<std::pair<int, float>> attn_logits;
  ~Model() {
    if (owned) ::operator delete(owned, std::align_val_t(64));
  }
  bool Open(const std::string& path) {
#if defined(_WIN32)
    int n = MultiByteToWideChar(CP_UTF8, MB_ERR_INVALID_CHARS, path.c_str(), -1, nullptr, 0);
    if (!n) return false; std::vector<wchar_t> wide(n);
    MultiByteToWideChar(CP_UTF8, MB_ERR_INVALID_CHARS, path.c_str(), -1, wide.data(), n);
    HANDLE file = CreateFileW(wide.data(), GENERIC_READ,
                              FILE_SHARE_READ | FILE_SHARE_WRITE | FILE_SHARE_DELETE,
                              nullptr, OPEN_EXISTING, FILE_ATTRIBUTE_NORMAL, nullptr);
    LARGE_INTEGER sz;
    if (file == INVALID_HANDLE_VALUE || !GetFileSizeEx(file, &sz) ||
        sz.QuadPart < 72 || sz.QuadPart > 128 * 1024 * 1024) {
      if (file != INVALID_HANDLE_VALUE) CloseHandle(file);
      return false;
    }
    size = size_t(sz.QuadPart);
    owned = static_cast<uint8_t*>(::operator new(size, std::align_val_t(64), std::nothrow));
    if (!owned) { CloseHandle(file); return false; }
    size_t got = 0;
    while (got < size) {
      DWORD chunk = static_cast<DWORD>(std::min<size_t>(size - got, 1 << 24));
      DWORD rd = 0;
      if (!ReadFile(file, owned + got, chunk, &rd, nullptr) || rd == 0) {
        CloseHandle(file);
        return false;
      }
      got += rd;
    }
    CloseHandle(file);
    data = owned;
#else
    int fd = open(path.c_str(), O_RDONLY); if (fd < 0) return false;
    struct stat st{};
    if (fstat(fd, &st) || !S_ISREG(st.st_mode) || st.st_size < 72 || st.st_size > 128 * 1024 * 1024) {
      close(fd);
      return false;
    }
    size = size_t(st.st_size);
    owned = static_cast<uint8_t*>(::operator new(size, std::align_val_t(64), std::nothrow));
    if (!owned) { close(fd); return false; }
    size_t got = 0;
    while (got < size) {
      ssize_t rd = read(fd, owned + got, std::min<size_t>(size - got, 1 << 24));
      if (rd < 0) {
        if (errno == EINTR) continue;
        close(fd);
        return false;
      }
      if (rd == 0) { close(fd); return false; }
      got += size_t(rd);
    }
    close(fd);
    data = owned;
#endif
    return data != nullptr;
  }
  int Token(uint32_t cp) const {
    auto p=std::lower_bound(vocab,vocab+v,cp); return p!=vocab+v && *p==cp ? int(p-vocab) : 0;
  }
  void Parse() {
    if(std::memcmp(data,"TFNR0001",8) || U32(data+8)!=1 || std::memcmp(data+size-4,"ENRT",4) || CRC(data,size-8)!=U32(data+size-8)) throw std::runtime_error("header/CRC");
    v=U32(data+12); d=U32(data+16); l=U32(data+20); h=U32(data+24); f=U32(data+28); seq=U32(data+32);
    theta=F32(data+36); lm=F32(data+40); len=F32(data+44); lmt9=F32(data+48); lent9=F32(data+52);
    if(v<3 || v>32768 || d<2 || d>640 || l<1 || l>12 || h<1 || h>d || d%h || (d/h)%2 || f<2 || f>2048 || seq<2 || seq>160 || !std::isfinite(theta) || theta<1 || !std::isfinite(lm) || !std::isfinite(len) || std::abs(lm)>100 || std::abs(len)>100 || !std::isfinite(lmt9) || !std::isfinite(lent9) || std::abs(lmt9)>100 || std::abs(lent9)>100 || U32(data+56)!=64) throw std::runtime_error("dimensions");
    size_t pos=64+size_t(v)*4;
    if(pos>size-8) throw std::runtime_error("vocab bounds");
    vocab=reinterpret_cast<const uint32_t*>(data+64);
    for(int i=0;i<v;++i) if(vocab[i]>0x10ffff || (vocab[i]>=0xd800 && vocab[i]<=0xdfff) || (i && vocab[i]<=vocab[i-1])) throw std::runtime_error("vocab order");
    if(vocab[0]!=0 || vocab[1]!=1 || vocab[2]!=2) throw std::runtime_error("special tokens");
    pos=(pos+63)&~size_t(63);
    if(U32(data+60)!=pos) throw std::runtime_error("offset");
    auto take=[&](size_t n) { pos=(pos+63)&~size_t(63); if(pos>size-8 || n>size-8-pos) throw std::runtime_error("tensor bounds"); const uint8_t* p=data+pos; pos+=n; return p; };
    auto floats=[&](int n, bool positive) { auto p=reinterpret_cast<const float*>(take(size_t(n)*4)); for(int i=0;i<n;++i) if(!std::isfinite(p[i]) || std::abs(p[i])>1e4 || (positive && p[i]<=0)) throw std::runtime_error("float"); return p; };
    auto mat=[&](int r,int c) { auto w=reinterpret_cast<const int8_t*>(take(size_t(r)*c)); return Matrix{r,c,w,floats(r,true)}; };
    emb=mat(v,d);
    for(int i=0;i<l;++i) { Layer a{}; a.attn=floats(d,false); a.q=mat(d,d); a.k=mat(d,d); a.v=mat(d,d); a.o=mat(d,d); a.ffn=floats(d,false); a.gate=mat(f,d); a.up=mat(f,d); a.down=mat(d,f); layers.push_back(a); }
    final_norm=floats(d,false);
    if(pos!=size-8) throw std::runtime_error("trailing payload");
    const int hd = d / h, half = hd / 2;
    rope_cos.resize(size_t(seq) * half);
    rope_sin.resize(size_t(seq) * half);
    for (int dep = 0; dep < seq; ++dep) {
      for (int p = 0; p < half; ++p) {
        float angle = dep * std::pow(theta, -float(2 * p) / hd);
        rope_cos[size_t(dep) * half + p] = std::cos(angle);
        rope_sin[size_t(dep) * half + p] = std::sin(angle);
      }
    }
  }
};
T9NeuralRescorer::T9NeuralRescorer()=default;
T9NeuralRescorer::~T9NeuralRescorer()=default;
T9NeuralRescorer& T9NeuralRescorer::Global() { static T9NeuralRescorer instance; return instance; }
bool T9NeuralRescorer::Load(const std::string& path) noexcept {
  Unload(); try { auto m=std::make_unique<Model>(); if(!m->Open(path)) return false; m->Parse(); model_=std::move(m); return true; } catch(...) { return false; }
}
void T9NeuralRescorer::Unload() noexcept { model_.reset(); }
void T9NeuralRescorer::SetInspectionPoolSize(int n) { inspection_pool=n>0 ? std::max(16,std::min(32,n)) : 0; }
int T9NeuralRescorer::InspectionPoolSize() { return inspection_pool; }
size_t T9NeuralRescorer::CharacterCount(const std::string& t) { try { return Decode(t).size(); } catch(...) { return 0; } }
bool T9NeuralRescorer::IsLightweight() const { return model_ && model_->l <= 4; }
double T9NeuralRescorer::Fuse(double r, double lm, size_t chars, bool t9) const { return model_ ? r+(t9 ? model_->lmt9 : model_->lm)*lm+(t9 ? model_->lent9 : model_->len)*chars : r; }
void T9NeuralRescorer::ClearCache() const { if(model_) model_->cache.clear(); }
size_t T9NeuralRescorer::LastComputedNodes() const { return model_ ? model_->computed : 0; }
bool T9NeuralRescorer::Score(const std::string& preceding, const std::vector<std::string>& texts, std::vector<double>* scores) const {
  return ScoreInternal(preceding, texts, scores, 32);
}
bool T9NeuralRescorer::ScorePrefixes(const std::string& preceding, const std::vector<std::string>& texts, std::vector<double>* scores) const {
  return ScoreInternal(preceding, texts, scores, 80);
}
bool T9NeuralRescorer::ScoreInternal(const std::string& preceding, const std::vector<std::string>& texts, std::vector<double>* scores, size_t max_texts) const {
  if(!model_ || !scores || texts.empty() || texts.size()>max_texts || preceding.size()>4096) return false;
  try {
    static constexpr size_t kMaxActiveTreeNodes = 440;
    static constexpr uint64_t kRetainStepWindow = 24;
    const bool retain_cache = true;
    const auto& m=*model_;
    const size_t max_retained_arena_nodes = m.l <= 4 ? size_t(960) : size_t(512);
    const uint64_t cur_step = ++m.step;
    struct Node { int token,parent,depth,count=0; std::vector<int> children; };
    std::vector<Node> nodes{{1,-1,0}};
    nodes.reserve(kMaxActiveTreeNodes);
    auto insert=[&](int p,int token) { for(int c:nodes[p].children) if(nodes[c].token==token) return c; if(nodes.size()>=kMaxActiveTreeNodes || nodes[p].depth+1>=m.seq) throw std::runtime_error("tree cap"); int c=int(nodes.size()); int depth=nodes[p].depth+1; nodes.push_back({token,p,depth}); nodes[p].children.push_back(c); return c; };
    auto ctx=Decode(preceding); int trunk=0;
    for(size_t i=ctx.size()>12 ? ctx.size()-12 : 0;i<ctx.size();++i) trunk=insert(trunk,m.Token(ctx[i]));
    std::vector<std::vector<int>> paths;
    paths.reserve(texts.size());
    for(const auto& text:texts) {
      if(text.size()>640) return false;
      auto decoded=Decode(text);
      // Admit complete candidates only, in original Rime order. A tail that
      // exceeds the cap remains untouched by the caller, never half-scored.
      if(nodes[trunk].depth+decoded.size()>=size_t(m.seq)) break;
      size_t extra=0; int cursor=trunk;
      for(uint32_t cp:decoded) {
        int child=-1;
        if(cursor>=0) for(int c:nodes[cursor].children) if(nodes[c].token==m.Token(cp)) { child=c; break; }
        if(child<0) ++extra;
        cursor=child;
      }
      if(nodes.size()+extra>kMaxActiveTreeNodes) break;
      std::vector<int> path; path.reserve(decoded.size()); int p=trunk;
      for(uint32_t cp:decoded) { p=insert(p,m.Token(cp)); path.push_back(p); ++nodes[p].count; }
      paths.push_back(std::move(path));
    }
    if(paths.size()<2) return false;
    // Match only complete ancestor identities via an O(1) open-addressing table.
    // Moving entries preserves exact fp32 values and bounds persistent memory.
    static constexpr size_t kOldHashCap = 4096;
    static constexpr size_t kOldHashMask = kOldHashCap - 1;
    int16_t old_hash_table[kOldHashCap];
    std::fill_n(old_hash_table, kOldHashCap, int16_t(-1));
    auto hash_parent_token = [](int parent, int token) -> size_t {
      uint32_t h = uint32_t(parent + 2) * 2654435761u;
      h ^= uint32_t(token) * 2246822519u;
      return size_t(h ^ (h >> 15)) & kOldHashMask;
    };
    for (size_t j = 0; j < m.cache.size() && j < 32767; ++j) {
      const auto& c = m.cache[j];
      if (c.token < 0) continue;
      size_t slot = hash_parent_token(c.parent, c.token);
      while (old_hash_table[slot] >= 0) slot = (slot + 1) & kOldHashMask;
      old_hash_table[slot] = int16_t(j);
    }

    std::vector<Model::CacheNode> cache;
    cache.reserve(retain_cache ? std::min(max_retained_arena_nodes, nodes.size() + m.cache.size()) : nodes.size());
    std::vector<int> old_slot(nodes.size(),-1);
    std::vector<int> new_index_of_old(m.cache.size(),-1);
    m.computed=0;
    std::vector<bool> retained(m.cache.size(),false);
    for(size_t u=0;u<nodes.size();++u) {
      const auto& node=nodes[u];
      int old_parent=node.parent<0 ? -1 : old_slot[node.parent];
      int match=-1;
      if((node.parent<0 || old_parent>=0) && !m.cache.empty()) {
        size_t slot = hash_parent_token(old_parent, node.token);
        while (old_hash_table[slot] >= 0) {
          int cand = int(old_hash_table[slot]);
          const auto& c = m.cache[size_t(cand)];
          if (c.token == node.token && c.parent == old_parent && c.depth == node.depth) {
            match = cand;
            break;
          }
          slot = (slot + 1) & kOldHashMask;
        }
      }
      old_slot[u]=match;
      if(match>=0) {
        retained[match]=true;
        new_index_of_old[match]=int(u);
      }
    }
    if(!retain_cache) {
      for(size_t j=0;j<m.cache.size();++j) if(!retained[j]) m.cache[j]=Model::CacheNode{-1,-1,0};
    }
    std::vector<int> fresh;
    fresh.reserve(nodes.size());
    for(size_t u=0;u<nodes.size();++u) {
      const auto& node=nodes[u]; int match=old_slot[u];
      if(match>=0) {
        cache.push_back(std::move(m.cache[match]));
        cache.back().parent=node.parent;
        cache.back().last_step=cur_step;
        continue;
      }
      ++m.computed; fresh.push_back(int(u));
      Model::CacheNode entry{node.token,node.parent,node.depth,cur_step};
      entry.hidden.resize(m.d); entry.keys.resize(m.l); entry.values.resize(m.l);
      for(int j=0;j<m.d;++j) entry.hidden[j]=m.emb.w[size_t(node.token)*m.d+j]*m.emb.scales[node.token];
      cache.push_back(std::move(entry));
    }
    const int n_fresh = int(fresh.size());
    const int hd = m.d / m.h, half = hd / 2;
    const float inv_sqrt_hd = 1.0f / std::sqrt(float(hd));
    auto& norms_flat = m.norms_flat;
    auto& q_flat = m.q_flat;
    auto& k_flat = m.k_flat;
    auto& v_flat = m.v_flat;
    auto& attn_flat = m.attn_flat;
    auto& proj_flat = m.proj_flat;
    auto& gate_flat = m.gate_flat;
    auto& up_flat = m.up_flat;
    auto& q_buf = m.q_buf;
    auto& scales_buf = m.scales_buf;
    auto& attn_logits = m.attn_logits;
    norms_flat.resize(size_t(n_fresh) * m.d);
    q_flat.resize(size_t(n_fresh) * m.d);
    k_flat.resize(size_t(n_fresh) * m.d);
    v_flat.resize(size_t(n_fresh) * m.d);
    attn_flat.resize(size_t(n_fresh) * m.d);
    proj_flat.resize(size_t(n_fresh) * m.d);
    gate_flat.resize(size_t(n_fresh) * m.f);
    up_flat.resize(size_t(n_fresh) * m.f);
    attn_logits.reserve(size_t(m.seq));

    for(int layer_idx=0;layer_idx<m.l && n_fresh>0;++layer_idx) {
      const auto& layer=m.layers[layer_idx];
      for(int n=0;n<n_fresh;++n) {
        NormInto(cache[fresh[n]].hidden.data(), layer.attn, m.d, norms_flat.data() + size_t(n) * m.d);
      }
      layer.q.ApplyFlat(norms_flat.data(), n_fresh, q_flat.data(), &q_buf, &scales_buf);
      layer.k.ApplyFlat(norms_flat.data(), n_fresh, k_flat.data(), &q_buf, &scales_buf);
      layer.v.ApplyFlat(norms_flat.data(), n_fresh, v_flat.data(), &q_buf, &scales_buf);
      for(int n=0;n<n_fresh;++n) {
        int u=fresh[n], dep=nodes[u].depth;
        const float* cr = m.rope_cos.data() + size_t(dep) * half;
        const float* sr = m.rope_sin.data() + size_t(dep) * half;
        float* qn = q_flat.data() + size_t(n) * m.d;
        float* kn = k_flat.data() + size_t(n) * m.d;
        float* vn = v_flat.data() + size_t(n) * m.d;
        RopePrecomputed(qn, m.h, hd, cr, sr);
        RopePrecomputed(kn, m.h, hd, cr, sr);
        cache[u].keys[layer_idx].assign(kn, kn + m.d);
        cache[u].values[layer_idx].assign(vn, vn + m.d);
      }
      std::fill(attn_flat.begin(), attn_flat.end(), 0.0f);
      for(int n=0;n<n_fresh;++n) {
        int u=fresh[n];
        const float* qn = q_flat.data() + size_t(n) * m.d;
        float* an = attn_flat.data() + size_t(n) * m.d;
        for(int h=0;h<m.h;++h) {
          attn_logits.clear();
          float peak=-std::numeric_limits<float>::infinity();
          const int h_off = h * hd;
          for(int a=u;a>=0;a=nodes[a].parent) {
            const float* ka = cache[a].keys[layer_idx].data() + h_off;
            float score=0;
            for(int j=0;j<hd;++j) score += qn[h_off + j] * ka[j];
            score *= inv_sqrt_hd;
            attn_logits.push_back({a, score});
            peak = std::max(peak, score);
          }
          float total=0;
          for(auto& pair:attn_logits) { pair.second = std::exp(pair.second - peak); total += pair.second; }
          const float inv_total = 1.0f / total;
          for(const auto& pair:attn_logits) {
            const float w_attn = pair.second * inv_total;
            const float* va = cache[pair.first].values[layer_idx].data() + h_off;
            for(int j=0;j<hd;++j) an[h_off + j] += w_attn * va[j];
          }
        }
      }
      layer.o.ApplyFlat(attn_flat.data(), n_fresh, proj_flat.data(), &q_buf, &scales_buf);
      for(int n=0;n<n_fresh;++n) {
        auto& hid = cache[fresh[n]].hidden;
        AddInPlace(hid.data(), proj_flat.data() + size_t(n) * m.d, m.d);
        NormInto(hid.data(), layer.ffn, m.d, norms_flat.data() + size_t(n) * m.d);
      }
      layer.gate.ApplyFlat(norms_flat.data(), n_fresh, gate_flat.data(), &q_buf, &scales_buf);
      layer.up.ApplyFlat(norms_flat.data(), n_fresh, up_flat.data(), &q_buf, &scales_buf);
      const size_t total_f = size_t(n_fresh) * m.f;
      for(size_t idx=0;idx<total_f;++idx) {
        float g = gate_flat[idx];
        gate_flat[idx] = (g / (1.0f + std::exp(-g))) * up_flat[idx];
      }
      layer.down.ApplyFlat(gate_flat.data(), n_fresh, proj_flat.data(), &q_buf, &scales_buf);
      for(int n=0;n<n_fresh;++n) {
        AddInPlace(cache[fresh[n]].hidden.data(), proj_flat.data() + size_t(n) * m.d, m.d);
      }
    }
    if(retain_cache) {
      // Preserve recently used KV nodes (including cut-band anchor branches and
      // deeper previous-keystroke nodes) within a 24-step bounded LRU arena.
      const uint64_t min_step = cur_step > kRetainStepWindow ? (cur_step - kRetainStepWindow) : 0;
      for(size_t j=0;j<m.cache.size() && cache.size()<max_retained_arena_nodes;++j) {
        if(retained[j]) continue;
        const auto& old_node = m.cache[j];
        if(old_node.token < 0 || old_node.last_step < min_step) continue;
        int mapped_parent = -1;
        if(old_node.parent >= 0) {
          if(size_t(old_node.parent) >= new_index_of_old.size()) continue;
          mapped_parent = new_index_of_old[old_node.parent];
          if(mapped_parent < 0) continue;
        }
        int new_idx = int(cache.size());
        cache.push_back(std::move(m.cache[j]));
        cache.back().parent = mapped_parent;
        new_index_of_old[j] = new_idx;
      }
    }
    m.cache=std::move(cache);
    std::vector<int> need_lm;
    std::vector<uint8_t> node_needs_edge(nodes.size(), 0);
    for(size_t u=0;u<nodes.size();++u) {
      bool need=false;
      for(int c:nodes[u].children) if(nodes[c].count>0 && nodes[c].count<int(paths.size())) { need=true; break; }
      if(!need) continue;
      node_needs_edge[u] = 1;
      if(m.cache[u].output.empty()) need_lm.push_back(int(u));
    }
    if(!need_lm.empty()) {
      const int n_lm = int(need_lm.size());
      norms_flat.resize(size_t(n_lm) * m.d);
      for(int idx=0;idx<n_lm;++idx) {
        int u = need_lm[idx];
        NormInto(m.cache[u].hidden.data(), m.final_norm, m.d, norms_flat.data() + size_t(idx) * m.d);
      }
      auto& logits_flat = m.logits_flat;
      logits_flat.resize(size_t(n_lm) * m.v);
      m.emb.ApplyFlat(norms_flat.data(), n_lm, logits_flat.data(), &q_buf, &scales_buf);
      for(int idx=0;idx<n_lm;++idx) {
        int u = need_lm[idx];
        auto& c = m.cache[u];
        const float* row_logits = logits_flat.data() + size_t(idx) * m.v;
        float peak = *std::max_element(row_logits, row_logits + m.v);
        double sum = 0;
        for(int j=0;j<m.v;++j) {
          float diff = row_logits[j] - peak;
          if(diff >= -20.0f) sum += double(std::expf(diff));
        }
        c.logz = double(peak) + std::log(sum);
        const float* norm_row = norms_flat.data() + size_t(idx) * m.d;
        float maximum = 0;
        for(int j=0;j<m.d;++j) maximum = std::max(maximum, std::abs(norm_row[j]));
        c.output_scale = ActivationScale(maximum);
        c.output.resize(m.d);
        const int8_t* q_row = q_buf.data() + size_t(idx) * m.d;
        std::memcpy(c.output.data(), q_row, size_t(m.d));
      }
    }
    std::vector<double> edge(nodes.size(),0);
    for(size_t u=0;u<nodes.size();++u) {
      if(!node_needs_edge[u]) continue;
      const auto& c=m.cache[u];
      for(int child:nodes[u].children) if(nodes[child].count>0 && nodes[child].count<int(paths.size())) {
        int token=nodes[child].token;
        float logit=float(Dot(m.emb.w+size_t(token)*m.d,c.output.data(),m.d))*c.output_scale*m.emb.scales[token];
        edge[child]=logit-c.logz;
      }
    }
    scores->assign(paths.size(),0);
    for(size_t k=0;k<paths.size();++k) for(int u:paths[k]) (*scores)[k]+=edge[u];
    const bool finite=std::all_of(scores->begin(),scores->end(),[](double x){return std::isfinite(x);});
    if(!finite) ClearCache();
    return finite;
  } catch(...) {
    // Entries may already have been moved while rebuilding the arena. Never
    // reuse their identities after an allocation/numeric failure.
    ClearCache();
    return false;
  }
}
} // namespace rime
