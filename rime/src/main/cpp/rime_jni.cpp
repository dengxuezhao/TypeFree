// SPDX-FileCopyrightText: 2015 - 2026 Rime community / TypeFree v3.6
// SPDX-License-Identifier: GPL-3.0-or-later

#include <jni.h>
#include <rime_api.h>
#include <rime/gear/t9_neural_rescorer.h>
#ifdef _WIN32
#ifndef WIN32_LEAN_AND_MEAN
#define WIN32_LEAN_AND_MEAN
#endif
#ifndef NOMINMAX
#define NOMINMAX
#endif
#include <windows.h>
#else
#include <rime/service.h>
#include <rime/lever/user_dict_manager.h>
#endif

#include <cmath>
#include <cstdint>
#include <cstdlib>
#include <cstring>
#include <filesystem>
#include <fstream>
#include <mutex>
#include <sstream>
#include <string>
#include <vector>

#ifdef __ANDROID__
#include <android/log.h>
#define LOG_TAG "TypeFreeRimeJNI"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)
#else
#include <cstdio>
#define LOGI(...)                                                       \
  do {                                                                  \
    std::fprintf(stderr, "[I/TypeFreeRimeJNI] ");                       \
    std::fprintf(stderr, __VA_ARGS__);                                  \
    std::fprintf(stderr, "\n");                                         \
  } while (0)
#define LOGW(...)                                                       \
  do {                                                                  \
    std::fprintf(stderr, "[W/TypeFreeRimeJNI] ");                       \
    std::fprintf(stderr, __VA_ARGS__);                                  \
    std::fprintf(stderr, "\n");                                         \
  } while (0)
#define LOGE(...)                                                       \
  do {                                                                  \
    std::fprintf(stderr, "[E/TypeFreeRimeJNI] ");                       \
    std::fprintf(stderr, __VA_ARGS__);                                  \
    std::fprintf(stderr, "\n");                                         \
  } while (0)
#endif

#ifdef _WIN32
static void declare_librime_module_dependencies() {
  HMODULE rime_mod = GetModuleHandleA("rime.dll");
  if (!rime_mod) {
    LOGW("declare_librime_module_dependencies: rime.dll module handle not found");
    return;
  }
  using RimeRequireModuleFn = void (*)();
  const char* module_symbols[] = {
      "rime_require_module_lua",
#ifdef TYPEFREE_ENABLE_OCTAGRAM
      "rime_require_module_octagram",
#endif
      "rime_require_module_predict",
  };
  for (const char* sym : module_symbols) {
    auto fn = reinterpret_cast<RimeRequireModuleFn>(GetProcAddress(rime_mod, sym));
    if (fn) {
      fn();
      LOGI("declare_librime_module_dependencies: loaded %s", sym);
    }
  }
}
#else
extern void rime_require_module_lua();
#ifdef TYPEFREE_ENABLE_OCTAGRAM
extern void rime_require_module_octagram();
#endif
extern void rime_require_module_predict();

static void declare_librime_module_dependencies() {
  rime_require_module_lua();
#ifdef TYPEFREE_ENABLE_OCTAGRAM
  rime_require_module_octagram();
#endif
  rime_require_module_predict();
}
#endif

namespace {

std::mutex g_mutex;
bool g_setup_done = false;
bool g_initialized = false;
RimeSessionId g_session_id = 0;
RimeSessionId g_probe_session_id = 0;
std::string g_probe_schema;
RimeSessionId g_temp_session_id = 0;
std::string g_temp_schema;
bool g_temp_session_active = false;
std::string g_shared_dir;
std::string g_user_dir;
std::string g_active_schema = "rime_ice";
std::string g_pending_commit;
bool g_incognito = false;
bool g_fixed_candidate_order = false;
bool g_enable_user_dict = true;
bool g_temp_incognito = false;
bool g_temp_fixed_candidate_order = false;
bool g_simplification = false;
bool g_traditionalization = false;
bool g_ascii_punct = false;

/**
 * Standard UTF-8 ByteArray <-> std::string JNI helpers.
 * Bypasses Android JNI Modified UTF-8 string conversion so 4-byte
 * supplementary CJK Extension B~I codepoints (e.g. U+29F7E `𩽾` = F0 A9 BD BE) cross the
 * JNI boundary losslessly without corruption or ART abort.
 */
std::string jbyteArrayToStdString(JNIEnv* env, jbyteArray bytes) {
  if (!bytes) return "";
  const jsize len = env->GetArrayLength(bytes);
  if (len <= 0) return "";
  std::string out(static_cast<size_t>(len), '\0');
  env->GetByteArrayRegion(bytes, 0, len, reinterpret_cast<jbyte*>(out.data()));
  return out;
}

jbyteArray stdStringToJByteArray(JNIEnv* env, const std::string& utf8) {
  const jsize len = static_cast<jsize>(utf8.size());
  jbyteArray arr = env->NewByteArray(len);
  if (!arr) return nullptr;
  if (len > 0) {
    env->SetByteArrayRegion(arr, 0, len, reinterpret_cast<const jbyte*>(utf8.data()));
  }
  return arr;
}

std::string jstringToStdString(JNIEnv* env, jstring jstr) {
  if (!jstr) return "";
  const jsize len = env->GetStringLength(jstr);
  if (len <= 0) return "";
  std::vector<jchar> utf16(static_cast<size_t>(len));
  env->GetStringRegion(jstr, 0, len, utf16.data());

  std::string out;
  out.reserve(static_cast<size_t>(len) * 3);
  size_t i = 0;
  const size_t ulen = utf16.size();
  while (i < ulen) {
    uint32_t cp = utf16[i++];
    if (cp >= 0xD800 && cp <= 0xDBFF) {
      if (i < ulen && utf16[i] >= 0xDC00 && utf16[i] <= 0xDFFF) {
        uint32_t low = utf16[i++];
        cp = 0x10000 + (((cp - 0xD800) << 10) | (low - 0xDC00));
      } else {
        cp = 0xFFFD;
      }
    } else if (cp >= 0xDC00 && cp <= 0xDFFF) {
      cp = 0xFFFD;
    }

    if (cp < 0x80) {
      out.push_back(static_cast<char>(cp));
    } else if (cp < 0x800) {
      out.push_back(static_cast<char>(0xC0 | (cp >> 6)));
      out.push_back(static_cast<char>(0x80 | (cp & 0x3F)));
    } else if (cp < 0x10000) {
      out.push_back(static_cast<char>(0xE0 | (cp >> 12)));
      out.push_back(static_cast<char>(0x80 | ((cp >> 6) & 0x3F)));
      out.push_back(static_cast<char>(0x80 | (cp & 0x3F)));
    } else {
      out.push_back(static_cast<char>(0xF0 | (cp >> 18)));
      out.push_back(static_cast<char>(0x80 | ((cp >> 12) & 0x3F)));
      out.push_back(static_cast<char>(0x80 | ((cp >> 6) & 0x3F)));
      out.push_back(static_cast<char>(0x80 | (cp & 0x3F)));
    }
  }
  return out;
}

jstring stdStringToJstring(JNIEnv* env, const std::string& str) {
  if (str.empty()) {
    return env->NewString(nullptr, 0);
  }
  std::vector<jchar> utf16;
  utf16.reserve(str.size());
  const auto* bytes = reinterpret_cast<const uint8_t*>(str.data());
  const size_t len = str.size();
  size_t i = 0;

  while (i < len) {
    uint32_t b0 = bytes[i];
    if (b0 < 0x80) {
      utf16.push_back(static_cast<jchar>(b0));
      i += 1;
    } else if ((b0 & 0xE0) == 0xC0) {
      if (i + 1 < len && (bytes[i + 1] & 0xC0) == 0x80) {
        uint32_t cp = ((b0 & 0x1F) << 6) | (bytes[i + 1] & 0x3F);
        if (cp >= 0x80) {
          utf16.push_back(static_cast<jchar>(cp));
        } else {
          utf16.push_back(0xFFFD);
        }
        i += 2;
      } else {
        utf16.push_back(0xFFFD);
        i += 1;
      }
    } else if ((b0 & 0xF0) == 0xE0) {
      if (i + 2 < len &&
          (bytes[i + 1] & 0xC0) == 0x80 &&
          (bytes[i + 2] & 0xC0) == 0x80) {
        uint32_t cp = ((b0 & 0x0F) << 12) |
                      ((bytes[i + 1] & 0x3F) << 6) |
                      (bytes[i + 2] & 0x3F);
        if (cp >= 0x800 && (cp < 0xD800 || cp > 0xDFFF)) {
          utf16.push_back(static_cast<jchar>(cp));
        } else {
          utf16.push_back(0xFFFD);
        }
        i += 3;
      } else {
        utf16.push_back(0xFFFD);
        i += 1;
      }
    } else if ((b0 & 0xF8) == 0xF0) {
      if (i + 3 < len &&
          (bytes[i + 1] & 0xC0) == 0x80 &&
          (bytes[i + 2] & 0xC0) == 0x80 &&
          (bytes[i + 3] & 0xC0) == 0x80) {
        uint32_t cp = ((b0 & 0x07) << 18) |
                      ((bytes[i + 1] & 0x3F) << 12) |
                      ((bytes[i + 2] & 0x3F) << 6) |
                      (bytes[i + 3] & 0x3F);
        if (cp >= 0x10000 && cp <= 0x10FFFF) {
          cp -= 0x10000;
          utf16.push_back(static_cast<jchar>(0xD800 + (cp >> 10)));
          utf16.push_back(static_cast<jchar>(0xDC00 + (cp & 0x3FF)));
        } else {
          utf16.push_back(0xFFFD);
        }
        i += 4;
      } else {
        utf16.push_back(0xFFFD);
        i += 1;
      }
    } else {
      utf16.push_back(0xFFFD);
      i += 1;
    }
  }
  return env->NewString(utf16.data(), static_cast<jsize>(utf16.size()));
}

jint countUtf16CodeUnits(const char* utf8, size_t maxBytes) {
  if (!utf8 || maxBytes == 0) return 0;
  const auto* bytes = reinterpret_cast<const uint8_t*>(utf8);
  size_t i = 0;
  jint units = 0;
  while (i < maxBytes) {
    uint32_t b0 = bytes[i];
    if (b0 == 0) break;
    if (b0 < 0x80) {
      units += 1;
      i += 1;
    } else if ((b0 & 0xE0) == 0xC0) {
      if (i + 1 < maxBytes && (bytes[i + 1] & 0xC0) == 0x80) {
        units += 1;
        i += 2;
      } else {
        units += 1;
        i += 1;
      }
    } else if ((b0 & 0xF0) == 0xE0) {
      if (i + 2 < maxBytes &&
          (bytes[i + 1] & 0xC0) == 0x80 &&
          (bytes[i + 2] & 0xC0) == 0x80) {
        units += 1;
        i += 3;
      } else {
        units += 1;
        i += 1;
      }
    } else if ((b0 & 0xF8) == 0xF0) {
      if (i + 3 < maxBytes &&
          (bytes[i + 1] & 0xC0) == 0x80 &&
          (bytes[i + 2] & 0xC0) == 0x80 &&
          (bytes[i + 3] & 0xC0) == 0x80) {
        uint32_t cp = ((b0 & 0x07) << 18) |
                      ((bytes[i + 1] & 0x3F) << 12) |
                      ((bytes[i + 2] & 0x3F) << 6) |
                      (bytes[i + 3] & 0x3F);
        units += (cp >= 0x10000 && cp <= 0x10FFFF) ? 2 : 1;
        i += 4;
      } else {
        units += 1;
        i += 1;
      }
    } else {
      units += 1;
      i += 1;
    }
  }
  return units;
}

void applySessionOptionsLocked(RimeApi* api, RimeSessionId sid) {
  if (!api || !sid) return;
  api->set_option(sid, "_incognito", g_incognito ? True : False);
  api->set_option(sid, "fixed_candidate_order", g_fixed_candidate_order ? True : False);
  api->set_option(sid, "enable_user_dict", g_enable_user_dict ? True : False);
  api->set_option(sid, "simplification", g_simplification ? True : False);
  api->set_option(sid, "traditionalization", g_traditionalization ? True : False);
  api->set_option(sid, "ascii_punct", g_ascii_punct ? True : False);
}

void applyTempSessionOptionsLocked(RimeApi* api, RimeSessionId sid) {
  if (!api || !sid) return;
  api->set_option(sid, "_incognito", g_temp_incognito ? True : False);
  api->set_option(sid, "enable_user_dict", g_temp_incognito ? False : True);
  api->set_option(sid, "fixed_candidate_order", g_temp_fixed_candidate_order ? True : False);
  api->set_option(sid, "simplification", g_simplification ? True : False);
  api->set_option(sid, "traditionalization", g_traditionalization ? True : False);
  api->set_option(sid, "ascii_punct", g_ascii_punct ? True : False);
}

std::filesystem::path utf8ToFsPath(const std::string& utf8) {
#ifdef _WIN32
  return std::filesystem::u8path(utf8);
#else
  return std::filesystem::path(utf8);
#endif
}

std::string fsPathToUtf8(const std::filesystem::path& p) {
#ifdef _WIN32
  return p.u8string();
#else
  return p.string();
#endif
}

constexpr double kMinTableFormatVersion = 4.0;  // librime table.cc: kTableFormatLowestCompatible = 4.0
// librime 1.17.0 prism.cc:33,110 enforces kPrismFormatVersion = 5.0 (Prism::Load rejects < 5.0, covering < 1.0..4.0).
constexpr double kMinPrismFormatVersion = 5.0;
constexpr double kFormatVersionEpsilon = 1e-9;

bool hasValidBinaryHeader(const std::filesystem::path& filePath,
                          const char* expectedPrefix,
                          double minFormatVersion,
                          size_t minBytes = 32) {
  std::error_code ec;
  if (!std::filesystem::is_regular_file(filePath, ec)) return false;
  const auto sz = std::filesystem::file_size(filePath, ec);
  if (ec || sz < minBytes) return false;
  const size_t prefixLen = std::strlen(expectedPrefix);
  if (prefixLen >= 32) return false;

  std::ifstream in(filePath, std::ios::binary);
  if (!in.is_open()) return false;
  char headerBuf[33] = {0};
  in.read(headerBuf, 32);
  const auto bytesRead = static_cast<size_t>(in.gcount());
  if (bytesRead < 32 || std::memcmp(headerBuf, expectedPrefix, prefixLen) != 0) {
    return false;
  }
  headerBuf[32] = '\0';
  const char* verStart = headerBuf + prefixLen;
  if (verStart[0] < '0' || verStart[0] > '9') {
    return false;
  }
  char* endPtr = nullptr;
  const double parsedVersion = std::strtod(verStart, &endPtr);
  if (endPtr == verStart || !std::isfinite(parsedVersion)) {
    return false;
  }
  return (parsedVersion + kFormatVersionEpsilon) >= minFormatVersion;
}

bool verifyDeployedRimeBinaryLocked(const std::filesystem::path& userBuild,
                                    const std::filesystem::path& sharedBuild,
                                    const std::string& fileName,
                                    const char* expectedPrefix,
                                    double minFormatVersion) {
  std::error_code ec;
  const auto userFile = userBuild / utf8ToFsPath(fileName);
  if (std::filesystem::exists(userFile, ec) && !ec) {
    // librime DeployedResourceResolver prefers user_data_dir/build over shared_data_dir/build.
    return hasValidBinaryHeader(userFile, expectedPrefix, minFormatVersion);
  }
  const auto sharedFile = sharedBuild / utf8ToFsPath(fileName);
  if (std::filesystem::exists(sharedFile, ec) && !ec) {
    return hasValidBinaryHeader(sharedFile, expectedPrefix, minFormatVersion);
  }
  return false;
}

bool purgeInvalidUserBuildBinaryIfPresentLocked(const std::filesystem::path& userBuild,
                                                const std::string& fileName,
                                                const char* expectedPrefix,
                                                double minFormatVersion) {
  std::error_code ec;
  const auto userFile = userBuild / utf8ToFsPath(fileName);
  if (std::filesystem::exists(userFile, ec) && !ec &&
      !hasValidBinaryHeader(userFile, expectedPrefix, minFormatVersion)) {
    LOGW("Removing incompatible compiled Rime binary: %s", fsPathToUtf8(userFile).c_str());
    std::filesystem::remove(userFile, ec);
    return true;
  }
  return false;
}

bool hasDictSourceOrBinaryCandidateLocked(const std::string& dictName,
                                          const std::string& tableFile,
                                          const std::string& prismFile,
                                          const std::filesystem::path& userBuild,
                                          const std::filesystem::path& sharedBuild) {
  std::error_code ec;
  const std::string dictYaml = dictName + ".dict.yaml";
  if (!g_user_dir.empty()) {
    const auto userDict = utf8ToFsPath(g_user_dir) / utf8ToFsPath(dictYaml);
    if (std::filesystem::is_regular_file(userDict, ec) && !ec) return true;
  }
  if (!g_shared_dir.empty()) {
    const auto sharedDict = utf8ToFsPath(g_shared_dir) / utf8ToFsPath(dictYaml);
    if (std::filesystem::is_regular_file(sharedDict, ec) && !ec) return true;
  }
  if (std::filesystem::exists(userBuild / utf8ToFsPath(tableFile), ec) && !ec) return true;
  if (std::filesystem::exists(sharedBuild / utf8ToFsPath(tableFile), ec) && !ec) return true;
  if (std::filesystem::exists(userBuild / utf8ToFsPath(prismFile), ec) && !ec) return true;
  if (std::filesystem::exists(sharedBuild / utf8ToFsPath(prismFile), ec) && !ec) return true;
  return false;
}

bool hasSchemaStableUserDictFallbackLocked(RimeApi* api, RimeConfig* cfg) {
  RimeConfigIterator iter = {nullptr};
  if (!api->config_begin_list(&iter, cfg, "engine/translators")) {
    return false;
  }
  const std::string kTablePrefix = "table_translator@";
  bool found = false;
  std::error_code ec;
  while (api->config_next(&iter)) {
    char specBuf[256] = {0};
    if (!api->config_get_string(cfg, iter.path, specBuf, sizeof(specBuf))) {
      continue;
    }
    std::string spec(specBuf);
    if (spec.rfind(kTablePrefix, 0) != 0) continue;
    std::string subNs = spec.substr(kTablePrefix.size());
    if (subNs.empty()) continue;
    char userDictBuf[256] = {0};
    const std::string userDictKey = subNs + "/user_dict";
    if (!api->config_get_string(cfg, userDictKey.c_str(), userDictBuf, sizeof(userDictBuf)) ||
        userDictBuf[0] == '\0') {
      continue;
    }
    const std::string txtFile = std::string(userDictBuf) + ".txt";
    if (!g_user_dir.empty() &&
        std::filesystem::is_regular_file(utf8ToFsPath(g_user_dir) / utf8ToFsPath(txtFile), ec) &&
        !ec) {
      found = true;
      break;
    }
    if (!g_shared_dir.empty() &&
        std::filesystem::is_regular_file(utf8ToFsPath(g_shared_dir) / utf8ToFsPath(txtFile), ec) &&
        !ec) {
      found = true;
      break;
    }
  }
  api->config_end(&iter);
  return found;
}

bool verifyTranslatorNamespaceBinariesLocked(RimeApi* api,
                                             RimeConfig* cfg,
                                             const std::string& ns,
                                             const std::filesystem::path& userBuild,
                                             const std::filesystem::path& sharedBuild,
                                             bool purgeInvalidUserCopies) {
  char dictBuf[256] = {0};
  const std::string dictKey = ns + "/dictionary";
  if (!api->config_get_string(cfg, dictKey.c_str(), dictBuf, sizeof(dictBuf)) ||
      dictBuf[0] == '\0') {
    return true;
  }
  const std::string dictName(dictBuf);
  char prismBuf[256] = {0};
  const std::string prismKey = ns + "/prism";
  const std::string prismName =
      (api->config_get_string(cfg, prismKey.c_str(), prismBuf, sizeof(prismBuf)) &&
       prismBuf[0] != '\0')
          ? std::string(prismBuf)
          : dictName;

  const std::string tableFile = dictName + ".table.bin";
  const std::string prismFile = prismName + ".prism.bin";
  bool purgedAny = false;
  if (purgeInvalidUserCopies) {
    purgedAny = purgeInvalidUserBuildBinaryIfPresentLocked(
                    userBuild, tableFile, "Rime::Table/", kMinTableFormatVersion) ||
                purgedAny;
    purgedAny = purgeInvalidUserBuildBinaryIfPresentLocked(
                    userBuild, prismFile, "Rime::Prism/", kMinPrismFormatVersion) ||
                purgedAny;
  }
  const bool tableOk = verifyDeployedRimeBinaryLocked(
      userBuild, sharedBuild, tableFile, "Rime::Table/", kMinTableFormatVersion);
  const bool prismOk = verifyDeployedRimeBinaryLocked(
      userBuild, sharedBuild, prismFile, "Rime::Prism/", kMinPrismFormatVersion);
  if (!tableOk || !prismOk) {
    if (ns == "translator" &&
        !purgedAny &&
        !hasDictSourceOrBinaryCandidateLocked(dictName, tableFile, prismFile, userBuild, sharedBuild) &&
        hasSchemaStableUserDictFallbackLocked(api, cfg)) {
      return true;
    }
    LOGW("verifyCompiledSchemaLocked: invalid binaries for ns='%s' (dict=%s prism=%s tableOk=%d prismOk=%d)",
         ns.c_str(), dictName.c_str(), prismName.c_str(), tableOk ? 1 : 0, prismOk ? 1 : 0);
    return false;
  }
  return true;
}

bool verifySchemaTranslatorBinariesLocked(RimeApi* api,
                                          RimeConfig* cfg,
                                          bool purgeInvalidUserCopies = false) {
  const std::filesystem::path userBuild = utf8ToFsPath(g_user_dir) / "build";
  const std::filesystem::path sharedBuild = utf8ToFsPath(g_shared_dir) / "build";

  // 1. Verify primary translator (`translator/dictionary` & `translator/prism`).
  const bool primaryOk = verifyTranslatorNamespaceBinariesLocked(
      api, cfg, "translator", userBuild, sharedBuild, purgeInvalidUserCopies);
  if (!primaryOk && !purgeInvalidUserCopies) {
    return false;
  }

  // 2. Verify all secondary `script_translator@<ns>` instances in `engine/translators`.
  RimeConfigIterator iter = {nullptr};
  if (!api->config_begin_list(&iter, cfg, "engine/translators")) {
    return primaryOk;
  }
  const std::string kPrefix = "script_translator@";
  bool allOk = primaryOk;
  while (api->config_next(&iter)) {
    char specBuf[256] = {0};
    if (!api->config_get_string(cfg, iter.path, specBuf, sizeof(specBuf))) {
      continue;
    }
    std::string spec(specBuf);
    if (spec.rfind(kPrefix, 0) != 0) continue;
    std::string ns = spec.substr(kPrefix.size());
    if (ns.empty() || ns == "translator") continue;

    if (!verifyTranslatorNamespaceBinariesLocked(
            api, cfg, ns, userBuild, sharedBuild, purgeInvalidUserCopies)) {
      allOk = false;
      if (!purgeInvalidUserCopies) {
        break;
      }
    }
  }
  api->config_end(&iter);
  return allOk;
}

bool verifyCompiledSchemaLocked(RimeApi* api, const std::string& schemaId) {
  if (!api || schemaId.empty()) return false;
  RimeConfig cfg = {nullptr};
  if (!api->schema_open(schemaId.c_str(), &cfg)) {
    return false;
  }
  char idBuf[256] = {0};
  Bool hasId = api->config_get_string(&cfg, "schema/schema_id", idBuf, sizeof(idBuf));
  bool binariesOk = (hasId == True && schemaId == idBuf)
                        ? verifySchemaTranslatorBinariesLocked(api, &cfg, false)
                        : false;
  api->config_close(&cfg);
  return binariesOk;
}

void purgeInvalidSchemaBinariesIfOpenableLocked(RimeApi* api, const std::string& schemaId) {
  if (!api || schemaId.empty()) return;
  RimeConfig cfg = {nullptr};
  if (!api->schema_open(schemaId.c_str(), &cfg)) {
    return;
  }
  verifySchemaTranslatorBinariesLocked(api, &cfg, true);
  api->config_close(&cfg);
}

std::string findSchemaSourceFileLocked(const std::string& schemaId) {
  if (schemaId.empty()) return "";
  namespace fs = std::filesystem;
  const std::string fileName = schemaId + ".schema.yaml";
  std::error_code ec;
  if (!g_user_dir.empty()) {
    fs::path userPath = utf8ToFsPath(g_user_dir) / utf8ToFsPath(fileName);
    if (fs::exists(userPath, ec) && fs::is_regular_file(userPath, ec)) {
      return fsPathToUtf8(userPath);
    }
  }
  if (!g_shared_dir.empty()) {
    fs::path sharedPath = utf8ToFsPath(g_shared_dir) / utf8ToFsPath(fileName);
    if (fs::exists(sharedPath, ec) && fs::is_regular_file(sharedPath, ec)) {
      return fsPathToUtf8(sharedPath);
    }
  }
  return "";
}

bool deploySchemaWithDependenciesLocked(RimeApi* api, const std::string& schemaId) {
  if (!api || schemaId.empty()) return false;
  const std::string schemaPath = findSchemaSourceFileLocked(schemaId);
  if (schemaPath.empty()) {
    LOGE("Schema source file not found for '%s'", schemaId.c_str());
    return false;
  }

  std::ifstream fin(utf8ToFsPath(schemaPath));
  if (fin.is_open()) {
    std::ostringstream ss;
    ss << fin.rdbuf();
    std::string yamlText = ss.str();
    RimeConfig rawCfg = {nullptr};
    api->config_init(&rawCfg);
    if (api->config_load_string(&rawCfg, yamlText.c_str())) {
      RimeConfigIterator iter{};
      if (api->config_begin_list(&iter, &rawCfg, "schema/dependencies")) {
        std::vector<std::string> deps;
        while (api->config_next(&iter)) {
          const char* depId = api->config_get_cstring(&rawCfg, iter.path);
          if (depId && depId[0] != '\0' && schemaId != depId) {
            deps.emplace_back(depId);
          }
        }
        api->config_end(&iter);
        for (const auto& depId : deps) {
          if (!verifyCompiledSchemaLocked(api, depId)) {
            const std::string depPath = findSchemaSourceFileLocked(depId);
            if (!depPath.empty()) {
              purgeInvalidSchemaBinariesIfOpenableLocked(api, depId);
              LOGI("Deploying dependency schema '%s' from %s", depId.c_str(), depPath.c_str());
              api->deploy_schema(depPath.c_str());
            }
          }
        }
      }
    }
    api->config_close(&rawCfg);
  }

  purgeInvalidSchemaBinariesIfOpenableLocked(api, schemaId);
  LOGI("Deploying target schema '%s' from %s", schemaId.c_str(), schemaPath.c_str());
  Bool deployOk = api->deploy_schema(schemaPath.c_str());
  return deployOk == True && verifyCompiledSchemaLocked(api, schemaId);
}

void destroyProbeSessionLocked(RimeApi* api) {
  g_probe_schema.clear();
  if (api && g_probe_session_id != 0) {
    if (api->find_session(g_probe_session_id)) {
      api->destroy_session(g_probe_session_id);
    }
    g_probe_session_id = 0;
  }
}

void destroyTempSessionLocked(RimeApi* api) {
  g_temp_session_active = false;
  g_temp_schema.clear();
  if (api && g_temp_session_id != 0) {
    if (api->find_session(g_temp_session_id)) {
      api->destroy_session(g_temp_session_id);
    }
    g_temp_session_id = 0;
  }
}

void cleanupCorruptUserDbDirsLocked() {
  if (g_user_dir.empty()) return;
  namespace fs = std::filesystem;
  std::error_code ec;
  fs::path userRoot = utf8ToFsPath(g_user_dir);
  if (!fs::exists(userRoot, ec) || !fs::is_directory(userRoot, ec)) return;
  const std::string suffix = ".userdb";
  for (fs::directory_iterator it(userRoot, ec), end; !ec && it != end; it.increment(ec)) {
    if (!fs::is_directory(it->path(), ec)) continue;
    std::string name = fsPathToUtf8(it->path().filename());
    if (name.size() > suffix.size() &&
        name.compare(name.size() - suffix.size(), suffix.size(), suffix) == 0) {
      if (!fs::exists(it->path() / "CURRENT", ec)) {
        LOGW("Removing uninitialized/corrupt userdb dir missing CURRENT: %s",
             fsPathToUtf8(it->path()).c_str());
        fs::remove_all(it->path(), ec);
      }
    }
  }
}

RimeSessionId ensureTempSessionLocked(RimeApi* api, const std::string& schemaId) {
  if (!api || !g_initialized || schemaId.empty()) return 0;
  const bool compiledOk = verifyCompiledSchemaLocked(api, schemaId);
  if (compiledOk &&
      g_temp_session_id != 0 &&
      api->find_session(g_temp_session_id) &&
      g_temp_schema == schemaId) {
    return g_temp_session_id;
  }
  if (!compiledOk) {
    LOGW("ensureTempSessionLocked: '%s' missing or incompatible binaries; attempting deploy_schema",
         schemaId.c_str());
    destroyTempSessionLocked(api);
    if (!deploySchemaWithDependenciesLocked(api, schemaId)) {
      LOGE("ensureTempSessionLocked: failed to compile '%s'", schemaId.c_str());
      return 0;
    }
  }
  if (g_temp_session_id == 0 || !api->find_session(g_temp_session_id)) {
    g_temp_session_id = api->create_session();
  }
  if (g_temp_session_id == 0) return 0;
  Bool ok = api->select_schema(g_temp_session_id, schemaId.c_str());
  char currentSchema[256] = {0};
  Bool hasCurrent = api->get_current_schema(g_temp_session_id, currentSchema, sizeof(currentSchema));
  if (!ok || !hasCurrent || schemaId != currentSchema) {
    return 0;
  }
  g_temp_schema = schemaId;
  applyTempSessionOptionsLocked(api, g_temp_session_id);
  return g_temp_session_id;
}

RimeSessionId ensureProbeSessionLocked(RimeApi* api) {
  if (!api || !g_initialized) return 0;
  bool created = false;
  if (g_probe_session_id == 0 || !api->find_session(g_probe_session_id)) {
    g_probe_session_id = api->create_session();
    g_probe_schema.clear();
    created = true;
  }
  if (g_probe_session_id != 0 && (created || (!g_active_schema.empty() && g_probe_schema != g_active_schema))) {
    if (!g_active_schema.empty()) {
      api->select_schema(g_probe_session_id, g_active_schema.c_str());
      g_probe_schema = g_active_schema;
    }
    api->set_option(g_probe_session_id, "_incognito", True);
    api->set_option(g_probe_session_id, "fixed_candidate_order", True);
    api->set_option(g_probe_session_id, "enable_user_dict", False);
  }
  return g_probe_session_id;
}

std::vector<std::string> probeSingleCodeOnSessionLocked(
    RimeApi* api,
    RimeSessionId probeSid,
    const std::string& code,
    int maxCount) {
  std::vector<std::string> texts;
  if (!api || !probeSid || code.empty() || maxCount <= 0) return texts;

  api->clear_composition(probeSid);
  // Drain any stale commit before probing
  RIME_STRUCT(RimeCommit, staleCommit);
  if (api->get_commit(probeSid, &staleCommit)) {
    api->free_commit(&staleCommit);
  }

  for (char c : code) {
    api->process_key(probeSid, static_cast<unsigned char>(c), 0);
  }

  texts.reserve(static_cast<size_t>(maxCount));
  RIME_STRUCT(RimeCommit, commit);
  if (api->get_commit(probeSid, &commit)) {
    if (commit.text && commit.text[0] != '\0') {
      texts.emplace_back(commit.text);
    }
    api->free_commit(&commit);
  }

  RimeCandidateListIterator iter{};
  if (api->candidate_list_from_index(probeSid, &iter, 0)) {
    while (static_cast<int>(texts.size()) < maxCount && api->candidate_list_next(&iter)) {
      if (iter.candidate.text && iter.candidate.text[0] != '\0') {
        texts.emplace_back(iter.candidate.text);
      }
    }
    api->candidate_list_end(&iter);
  }

  api->clear_composition(probeSid);
  return texts;
}

RimeSessionId ensureSessionLocked(RimeApi* api) {
  if (!api || !g_initialized) return 0;
  if (g_temp_session_active && g_temp_session_id != 0 && api->find_session(g_temp_session_id)) {
    return g_temp_session_id;
  }
  if (g_session_id == 0 || !api->find_session(g_session_id)) {
    g_session_id = api->create_session();
    if (g_session_id != 0 && !g_active_schema.empty()) {
      api->select_schema(g_session_id, g_active_schema.c_str());
    }
    applySessionOptionsLocked(api, g_session_id);
  }
  return g_session_id;
}

void drainCommitLocked(RimeApi* api, RimeSessionId sid) {
  if (!api || !sid) return;
  RIME_STRUCT(RimeCommit, commit);
  if (api->get_commit(sid, &commit)) {
    if (commit.text) {
      g_pending_commit = commit.text;
    }
    api->free_commit(&commit);
  }
}

std::vector<std::string> collectCandidateItemsLocked(RimeApi* api, RimeSessionId sid, int maxCount) {
  std::vector<std::string> items;
  if (!api || !sid || maxCount <= 0) return items;
  items.reserve(static_cast<size_t>(maxCount));
  RimeCandidateListIterator iter{};
  if (api->candidate_list_from_index(sid, &iter, 0)) {
    int count = 0;
    while (count < maxCount && api->candidate_list_next(&iter)) {
      std::string text = iter.candidate.text ? iter.candidate.text : "";
      std::string comment = iter.candidate.comment ? iter.candidate.comment : "";
      items.push_back(text + "\t" + comment);
      ++count;
    }
    api->candidate_list_end(&iter);
  }
  return items;
}

}  // namespace

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM* /* jvm */, void* /* reserved */) {
  declare_librime_module_dependencies();
  return JNI_VERSION_1_6;
}

namespace {
void discoverNeuralModelLocked() {
  auto& model = rime::T9NeuralRescorer::Global();
  model.Unload();
  const std::string dirs[] = {g_user_dir, g_shared_dir};
  for (const char* name : {"typefree-zh-neural-plus.tfnr", "typefree-t9-neural-plus.tfnr",
                           "typefree-zh-neural-lt.tfnr", "typefree-t9-neural-lt.tfnr"}) {
    for (const auto& dir : dirs) {
      if (dir.empty()) continue;
      const auto path = utf8ToFsPath(dir) / utf8ToFsPath(name);
      std::error_code ec;
      if (std::filesystem::is_regular_file(path, ec) && !ec &&
          model.Load(fsPathToUtf8(path))) {
        return;
      }
    }
  }
}
}
extern "C" JNIEXPORT jboolean JNICALL
Java_com_typefree_rime_RimeBridge_nativeNeuralLoad(JNIEnv* env, jobject, jbyteArray path) {
  std::lock_guard<std::mutex> lock(g_mutex);
  return rime::T9NeuralRescorer::Global().Load(jbyteArrayToStdString(env,path));
}
extern "C" JNIEXPORT void JNICALL
Java_com_typefree_rime_RimeBridge_nativeNeuralUnload(JNIEnv*, jobject) {
  std::lock_guard<std::mutex> lock(g_mutex); rime::T9NeuralRescorer::Global().Unload();
}
extern "C" JNIEXPORT jboolean JNICALL
Java_com_typefree_rime_RimeBridge_nativeNeuralIsLoaded(JNIEnv*, jobject) {
  std::lock_guard<std::mutex> lock(g_mutex); return rime::T9NeuralRescorer::Global().IsLoaded();
}
extern "C" JNIEXPORT void JNICALL
Java_com_typefree_rime_RimeBridge_nativeNeuralClearCache(JNIEnv*, jobject) {
  std::lock_guard<std::mutex> lock(g_mutex); rime::T9NeuralRescorer::Global().ClearCache();
}
extern "C" JNIEXPORT void JNICALL
Java_com_typefree_rime_RimeBridge_nativeNeuralPoolSize(JNIEnv*, jobject, jint size) {
  std::lock_guard<std::mutex> lock(g_mutex); rime::T9NeuralRescorer::SetInspectionPoolSize(size);
}
extern "C" JNIEXPORT jdoubleArray JNICALL
Java_com_typefree_rime_RimeBridge_nativeNeuralScore(JNIEnv* env, jobject, jbyteArray preceding, jobjectArray texts) {
  std::lock_guard<std::mutex> lock(g_mutex);
  if (!texts || !preceding) return nullptr;
  const jsize n = env->GetArrayLength(texts);
  if (n < 1 || n > 32) return nullptr;
  std::vector<std::string> candidates;
  for (jsize i=0; i<n; ++i) {
    auto item = static_cast<jbyteArray>(env->GetObjectArrayElement(texts,i));
    if (!item) return nullptr;
    candidates.push_back(jbyteArrayToStdString(env,item)); env->DeleteLocalRef(item);
  }
  std::vector<double> scores;
  if (!rime::T9NeuralRescorer::Global().Score(jbyteArrayToStdString(env,preceding),candidates,&scores)) return nullptr;
  auto result = env->NewDoubleArray(static_cast<jsize>(scores.size()));
  if (result) env->SetDoubleArrayRegion(result,0,static_cast<jsize>(scores.size()),scores.data());
  return result;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_typefree_rime_RimeBridge_nativeInitialize(
    JNIEnv* env,
    jobject /* thiz */,
    jstring sharedDir,
    jstring userDir) {
  std::lock_guard<std::mutex> lock(g_mutex);
  RimeApi* api = rime_get_api();
  if (!api) {
    LOGE("rime_get_api() returned null");
    return JNI_FALSE;
  }

  g_shared_dir = jstringToStdString(env, sharedDir);
  g_user_dir = jstringToStdString(env, userDir);

  RIME_STRUCT(RimeTraits, traits);
  traits.shared_data_dir = g_shared_dir.c_str();
  traits.user_data_dir = g_user_dir.c_str();
  traits.log_dir = "";
  traits.distribution_name = "TypeFree";
  traits.distribution_code_name = "typefree";
  traits.distribution_version = "3.6.0";
  traits.app_name = "rime.typefree";

  if (!g_setup_done) {
    declare_librime_module_dependencies();
    api->setup(&traits);
    g_setup_done = true;
  }

  if (g_initialized) {
    destroyProbeSessionLocked(api);
    destroyTempSessionLocked(api);
    if (g_session_id != 0) {
      api->destroy_session(g_session_id);
      g_session_id = 0;
    }
    if (api->join_maintenance_thread) {
      api->join_maintenance_thread();
    }
    api->finalize();
    g_initialized = false;
  }

  g_simplification = false;
  g_traditionalization = false;
  g_ascii_punct = false;
  cleanupCorruptUserDbDirsLocked();
  api->initialize(&traits);
  g_initialized = true;
  discoverNeuralModelLocked();
  LOGI("librime %s initialized (shared=%s, user=%s)",
       api->get_version() ? api->get_version() : "unknown",
       g_shared_dir.c_str(),
       g_user_dir.c_str());
  return JNI_TRUE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_typefree_rime_RimeBridge_nativeDeploy(
    JNIEnv* env,
    jobject /* thiz */,
    jstring schemaId) {
  std::lock_guard<std::mutex> lock(g_mutex);
  RimeApi* api = rime_get_api();
  if (!api || !g_initialized) return JNI_FALSE;

  std::string requestedSchema = jstringToStdString(env, schemaId);
  if (!requestedSchema.empty()) {
    g_active_schema = requestedSchema;
  }

  destroyProbeSessionLocked(api);
  destroyTempSessionLocked(api);
  if (g_session_id != 0) {
    api->destroy_session(g_session_id);
    g_session_id = 0;
  }

  cleanupCorruptUserDbDirsLocked();
  if (api->start_maintenance(True)) {
    api->join_maintenance_thread();
  }

  if (!g_active_schema.empty() && !verifyCompiledSchemaLocked(api, g_active_schema)) {
    LOGW("Schema '%s' missing compiled output after maintenance; attempting explicit deploy_schema",
         g_active_schema.c_str());
    if (!deploySchemaWithDependenciesLocked(api, g_active_schema)) {
      LOGE("Explicit deploy_schema failed for '%s'", g_active_schema.c_str());
      return JNI_FALSE;
    }
  }

  g_session_id = api->create_session();
  if (g_session_id == 0) {
    LOGE("Failed to create Rime session after deploy");
    return JNI_FALSE;
  }

  if (!g_active_schema.empty()) {
    if (!verifyCompiledSchemaLocked(api, g_active_schema)) {
      LOGE("Compiled schema validation failed for '%s'", g_active_schema.c_str());
      return JNI_FALSE;
    }
    Bool selectOk = api->select_schema(g_session_id, g_active_schema.c_str());
    char currentSchema[256] = {0};
    Bool hasCurrent = api->get_current_schema(g_session_id, currentSchema, sizeof(currentSchema));
    if (!selectOk || !hasCurrent || g_active_schema != currentSchema) {
      LOGE("select_schema failed for '%s' (selectOk=%d, current='%s')",
           g_active_schema.c_str(),
           static_cast<int>(selectOk),
           currentSchema);
      return JNI_FALSE;
    }
    applySessionOptionsLocked(api, g_session_id);
  }
  discoverNeuralModelLocked();
  LOGI("librime deploy complete (activeSchema=%s, session=%lu)",
       g_active_schema.c_str(),
       static_cast<unsigned long>(g_session_id));
  return JNI_TRUE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_typefree_rime_RimeBridge_nativeSelectSchema(
    JNIEnv* env,
    jobject /* thiz */,
    jstring schemaId) {
  std::lock_guard<std::mutex> lock(g_mutex);
  RimeApi* api = rime_get_api();
  if (!api || !g_initialized) return JNI_FALSE;

  std::string target = jstringToStdString(env, schemaId);
  if (target.empty()) return JNI_FALSE;
  g_temp_session_active = false;
  g_active_schema = target;

  const bool compiledOk = verifyCompiledSchemaLocked(api, g_active_schema);
  if (compiledOk && g_session_id != 0 && api->find_session(g_session_id)) {
    char existingSchema[256] = {0};
    if (api->get_current_schema(g_session_id, existingSchema, sizeof(existingSchema)) &&
        g_active_schema == existingSchema) {
      applySessionOptionsLocked(api, g_session_id);
      return JNI_TRUE;
    }
  }

  if (!compiledOk) {
    LOGW("nativeSelectSchema: '%s' not yet compiled or incompatible binary version; attempting deploy_schema",
         g_active_schema.c_str());
    // Destroy existing sessions holding stale Table/Prism instances before recompiling so
    // librime loads the rebuilt binaries cleanly into the newly created session.
    destroyProbeSessionLocked(api);
    destroyTempSessionLocked(api);
    if (g_session_id != 0) {
      if (api->find_session(g_session_id)) {
        api->destroy_session(g_session_id);
      }
      g_session_id = 0;
    }
    if (!deploySchemaWithDependenciesLocked(api, g_active_schema)) {
      LOGE("nativeSelectSchema: failed to compile '%s'", g_active_schema.c_str());
      return JNI_FALSE;
    }
  }

  RimeSessionId sid = ensureSessionLocked(api);
  if (!sid) return JNI_FALSE;
  Bool ok = api->select_schema(sid, g_active_schema.c_str());
  char currentSchema[256] = {0};
  Bool hasCurrent = api->get_current_schema(sid, currentSchema, sizeof(currentSchema));
  applySessionOptionsLocked(api, sid);
  // Defer `g_probe_session_id` schema alignment lazily to `ensureProbeSessionLocked` so switching
  // to non-probing schemas (Pinyin / Double Pinyin / T9) never pays double ConcreteEngine load +
  // double `user.yaml` disk writes on the synchronous schema-switch path.
  return (ok == True && hasCurrent == True && g_active_schema == currentSchema)
      ? JNI_TRUE
      : JNI_FALSE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_typefree_rime_RimeBridge_nativeWarmupTempSchema(
    JNIEnv* env,
    jobject /* thiz */,
    jstring schemaId) {
  std::lock_guard<std::mutex> lock(g_mutex);
  RimeApi* api = rime_get_api();
  if (!api || !g_initialized) return JNI_FALSE;
  std::string target = jstringToStdString(env, schemaId);
  if (target.empty()) return JNI_FALSE;
  return ensureTempSessionLocked(api, target) != 0 ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_typefree_rime_RimeBridge_nativeEnterTempSchema(
    JNIEnv* env,
    jobject /* thiz */,
    jstring schemaId) {
  std::lock_guard<std::mutex> lock(g_mutex);
  RimeApi* api = rime_get_api();
  if (!api || !g_initialized) return JNI_FALSE;
  std::string target = jstringToStdString(env, schemaId);
  if (target.empty()) return JNI_FALSE;
  RimeSessionId sid = ensureTempSessionLocked(api, target);
  if (!sid) return JNI_FALSE;
  applyTempSessionOptionsLocked(api, sid);
  api->clear_composition(sid);
  g_pending_commit.clear();
  g_temp_session_active = true;
  return JNI_TRUE;
}

extern "C" JNIEXPORT void JNICALL
Java_com_typefree_rime_RimeBridge_nativeExitTempSchema(
    JNIEnv* /* env */,
    jobject /* thiz */) {
  std::lock_guard<std::mutex> lock(g_mutex);
  g_temp_session_active = false;
  g_pending_commit.clear();
  RimeApi* api = rime_get_api();
  if (api && g_initialized && g_temp_session_id != 0 && api->find_session(g_temp_session_id)) {
    api->clear_composition(g_temp_session_id);
  }
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_typefree_rime_RimeBridge_nativeProcessKey(
    JNIEnv* /* env */,
    jobject /* thiz */,
    jint keyCode,
    jint mask) {
  std::lock_guard<std::mutex> lock(g_mutex);
  RimeApi* api = rime_get_api();
  RimeSessionId sid = ensureSessionLocked(api);
  if (!sid) return JNI_FALSE;

  g_pending_commit.clear();
  Bool handled = api->process_key(sid, static_cast<int>(keyCode), static_cast<int>(mask));
  drainCommitLocked(api, sid);
  return handled ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_typefree_rime_RimeBridge_nativeProcessKeyText(
    JNIEnv* env,
    jobject /* thiz */,
    jstring keys) {
  std::lock_guard<std::mutex> lock(g_mutex);
  RimeApi* api = rime_get_api();
  RimeSessionId sid = ensureSessionLocked(api);
  if (!sid) return JNI_FALSE;

  std::string seq = jstringToStdString(env, keys);
  g_pending_commit.clear();
  api->clear_composition(sid);
  if (seq.empty()) return JNI_TRUE;

  // Fast batch composition path for multi-character sentence Pinyin / Double Pinyin / T9
  // replay (`seq.size() >= 2`): `api->set_input` updates `Context` in a single `Compose()`
  // pass instead of running N intermediate full graph + Poet evaluations per character.
  bool canBatchSetInput =
      seq.size() >= 2 &&
      RIME_API_AVAILABLE(api, set_input) &&
      api->get_option(sid, "ascii_mode") == False;
  if (canBatchSetInput) {
    if (g_active_schema == "t9") {
      canBatchSetInput = (seq[0] != '\'');
      for (size_t i = 0; canBatchSetInput && i < seq.size(); ++i) {
        const char c = seq[i];
        canBatchSetInput =
            (c >= 'a' && c <= 'z') || (c >= '2' && c <= '9') || c == '\'';
      }
    } else if (g_active_schema == "rime_ice") {
      canBatchSetInput = (seq[0] >= 'a' && seq[0] <= 'z' && seq[0] != 'v');
      for (size_t i = 0; canBatchSetInput && i < seq.size(); ++i) {
        const char c = seq[i];
        canBatchSetInput = (c >= 'a' && c <= 'z') || c == '\'';
      }
    } else if (g_active_schema.rfind("double_pinyin", 0) == 0) {
      const bool allowSemicolon =
          (g_active_schema == "double_pinyin_mspy" ||
           g_active_schema == "double_pinyin_sogou" ||
           g_active_schema == "double_pinyin_ziguang");
      canBatchSetInput = (seq[0] >= 'a' && seq[0] <= 'z');
      for (size_t i = 0; canBatchSetInput && i < seq.size(); ++i) {
        const char c = seq[i];
        canBatchSetInput =
            (c >= 'a' && c <= 'z') || c == '\'' || (allowSemicolon && c == ';');
      }
    } else {
      canBatchSetInput = false;
    }
  }

  Bool ok = canBatchSetInput ? api->set_input(sid, seq.c_str())
                             : api->simulate_key_sequence(sid, seq.c_str());
  drainCommitLocked(api, sid);
  return ok ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_typefree_rime_RimeBridge_nativeGetPreedit(
    JNIEnv* env,
    jobject /* thiz */) {
  std::lock_guard<std::mutex> lock(g_mutex);
  RimeApi* api = rime_get_api();
  RimeSessionId sid = ensureSessionLocked(api);
  if (!sid) return stdStringToJstring(env, "");

  std::string preedit;
  RIME_STRUCT(RimeContext, ctx);
  if (api->get_context(sid, &ctx)) {
    if (ctx.composition.preedit) {
      preedit = ctx.composition.preedit;
    }
    api->free_context(&ctx);
  }
  return stdStringToJstring(env, preedit);
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_typefree_rime_RimeBridge_nativeGetPreeditUtf8(
    JNIEnv* env,
    jobject /* thiz */) {
  std::lock_guard<std::mutex> lock(g_mutex);
  RimeApi* api = rime_get_api();
  RimeSessionId sid = ensureSessionLocked(api);
  if (!sid) return stdStringToJByteArray(env, "");

  std::string preedit;
  RIME_STRUCT(RimeContext, ctx);
  if (api->get_context(sid, &ctx)) {
    if (ctx.composition.preedit) {
      preedit = ctx.composition.preedit;
    }
    api->free_context(&ctx);
  }
  return stdStringToJByteArray(env, preedit);
}

extern "C" JNIEXPORT jint JNICALL
Java_com_typefree_rime_RimeBridge_nativeGetCursorPos(
    JNIEnv* /* env */,
    jobject /* thiz */) {
  std::lock_guard<std::mutex> lock(g_mutex);
  RimeApi* api = rime_get_api();
  RimeSessionId sid = ensureSessionLocked(api);
  if (!sid) return 0;

  jint utf16Pos = 0;
  RIME_STRUCT(RimeContext, ctx);
  if (api->get_context(sid, &ctx)) {
    if (ctx.composition.preedit) {
      const size_t totalBytes = std::strlen(ctx.composition.preedit);
      const size_t clampedBytes =
          ctx.composition.cursor_pos < totalBytes ? ctx.composition.cursor_pos : totalBytes;
      utf16Pos = countUtf16CodeUnits(ctx.composition.preedit, clampedBytes);
    }
    api->free_context(&ctx);
  }
  return utf16Pos;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_typefree_rime_RimeBridge_nativeGetRawInput(
    JNIEnv* env,
    jobject /* thiz */) {
  std::lock_guard<std::mutex> lock(g_mutex);
  RimeApi* api = rime_get_api();
  RimeSessionId sid = ensureSessionLocked(api);
  if (!sid) return stdStringToJstring(env, "");

  const char* input = api->get_input(sid);
  return stdStringToJstring(env, input ? input : "");
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_typefree_rime_RimeBridge_nativeGetRawInputUtf8(
    JNIEnv* env,
    jobject /* thiz */) {
  std::lock_guard<std::mutex> lock(g_mutex);
  RimeApi* api = rime_get_api();
  RimeSessionId sid = ensureSessionLocked(api);
  if (!sid) return stdStringToJByteArray(env, "");

  const char* input = api->get_input(sid);
  return stdStringToJByteArray(env, input ? input : "");
}

extern "C" JNIEXPORT jobjectArray JNICALL
Java_com_typefree_rime_RimeBridge_nativeGetCandidates(
    JNIEnv* env,
    jobject /* thiz */,
    jint maxCount) {
  std::lock_guard<std::mutex> lock(g_mutex);
  jclass strCls = env->FindClass("java/lang/String");
  RimeApi* api = rime_get_api();
  RimeSessionId sid = ensureSessionLocked(api);
  if (!sid || maxCount <= 0) {
    return env->NewObjectArray(0, strCls, nullptr);
  }

  auto items = collectCandidateItemsLocked(api, sid, static_cast<int>(maxCount));
  jobjectArray arr = env->NewObjectArray(static_cast<jsize>(items.size()), strCls, nullptr);
  for (size_t i = 0; i < items.size(); ++i) {
    jstring js = stdStringToJstring(env, items[i]);
    env->SetObjectArrayElement(arr, static_cast<jsize>(i), js);
    env->DeleteLocalRef(js);
  }
  return arr;
}

extern "C" JNIEXPORT jobjectArray JNICALL
Java_com_typefree_rime_RimeBridge_nativeGetCandidatesUtf8(
    JNIEnv* env,
    jobject /* thiz */,
    jint maxCount) {
  std::lock_guard<std::mutex> lock(g_mutex);
  jclass byteArrCls = env->FindClass("[B");
  RimeApi* api = rime_get_api();
  RimeSessionId sid = ensureSessionLocked(api);
  if (!sid || maxCount <= 0) {
    return env->NewObjectArray(0, byteArrCls, nullptr);
  }

  auto items = collectCandidateItemsLocked(api, sid, static_cast<int>(maxCount));
  jobjectArray arr = env->NewObjectArray(static_cast<jsize>(items.size()), byteArrCls, nullptr);
  for (size_t i = 0; i < items.size(); ++i) {
    jbyteArray jb = stdStringToJByteArray(env, items[i]);
    env->SetObjectArrayElement(arr, static_cast<jsize>(i), jb);
    env->DeleteLocalRef(jb);
  }
  return arr;
}

/**
 * Isolated read-only candidate prober for Track 5.2 702-slot (`26 + 676`) dynamic index building:
 * reuses a persistent `_incognito` probe session with `clear_composition` so probing never disturbs
 * active typing or `*.userdb`, and avoids repeated session creation / schema loading overhead.
 */
extern "C" JNIEXPORT jobjectArray JNICALL
Java_com_typefree_rime_RimeBridge_nativeProbeCandidatesForCodeUtf8(
    JNIEnv* env,
    jobject /* thiz */,
    jbyteArray codeUtf8,
    jint maxCount) {
  std::lock_guard<std::mutex> lock(g_mutex);
  jclass byteArrCls = env->FindClass("[B");
  RimeApi* api = rime_get_api();
  if (!api || !g_initialized || maxCount <= 0) {
    return env->NewObjectArray(0, byteArrCls, nullptr);
  }

  std::string code = jbyteArrayToStdString(env, codeUtf8);
  if (code.empty()) {
    return env->NewObjectArray(0, byteArrCls, nullptr);
  }

  RimeSessionId probeSid = ensureProbeSessionLocked(api);
  if (!probeSid) {
    return env->NewObjectArray(0, byteArrCls, nullptr);
  }

  auto texts = probeSingleCodeOnSessionLocked(api, probeSid, code, static_cast<int>(maxCount));
  jobjectArray arr = env->NewObjectArray(static_cast<jsize>(texts.size()), byteArrCls, nullptr);
  for (size_t i = 0; i < texts.size(); ++i) {
    jbyteArray jb = stdStringToJByteArray(env, texts[i]);
    env->SetObjectArrayElement(arr, static_cast<jsize>(i), jb);
    env->DeleteLocalRef(jb);
  }
  return arr;
}

/**
 * Batch prober reusing the persistent `_incognito` probe session (`ensureProbeSessionLocked`):
 * probes all codes in a single JNI crossing with `clear_composition` between slots without
 * repeatedly creating/destroying Rime sessions, reloading translators, or rewriting `user.yaml`.
 * Each slot result is returned as UTF-8 bytes joined by ASCII Unit Separator (`0x1F`).
 */
extern "C" JNIEXPORT jobjectArray JNICALL
Java_com_typefree_rime_RimeBridge_nativeProbeBatchCodesUtf8(
    JNIEnv* env,
    jobject /* thiz */,
    jobjectArray codesUtf8,
    jint maxCount) {
  std::lock_guard<std::mutex> lock(g_mutex);
  jclass byteArrCls = env->FindClass("[B");
  RimeApi* api = rime_get_api();
  if (!api || !g_initialized || !codesUtf8 || maxCount <= 0) {
    return env->NewObjectArray(0, byteArrCls, nullptr);
  }

  const jsize total = env->GetArrayLength(codesUtf8);
  if (total <= 0) {
    return env->NewObjectArray(0, byteArrCls, nullptr);
  }

  RimeSessionId probeSid = ensureProbeSessionLocked(api);
  if (!probeSid) {
    return env->NewObjectArray(0, byteArrCls, nullptr);
  }

  jobjectArray resultArr = env->NewObjectArray(total, byteArrCls, nullptr);
  const int limit = static_cast<int>(maxCount);
  for (jsize i = 0; i < total; ++i) {
    auto* codeElem = static_cast<jbyteArray>(env->GetObjectArrayElement(codesUtf8, i));
    std::string code = jbyteArrayToStdString(env, codeElem);
    if (codeElem) {
      env->DeleteLocalRef(codeElem);
    }

    auto texts = probeSingleCodeOnSessionLocked(api, probeSid, code, limit);
    std::string joined;
    for (size_t k = 0; k < texts.size(); ++k) {
      if (k > 0) joined.push_back('\x1f');
      joined.append(texts[k]);
    }
    jbyteArray jb = stdStringToJByteArray(env, joined);
    env->SetObjectArrayElement(resultArr, i, jb);
    if (jb) {
      env->DeleteLocalRef(jb);
    }
  }

  return resultArr;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_typefree_rime_RimeBridge_nativeSelectCandidate(
    JNIEnv* env,
    jobject /* thiz */,
    jint index) {
  std::lock_guard<std::mutex> lock(g_mutex);
  RimeApi* api = rime_get_api();
  RimeSessionId sid = ensureSessionLocked(api);
  if (!sid || index < 0) return nullptr;

  g_pending_commit.clear();
  if (!api->select_candidate(sid, static_cast<size_t>(index))) {
    return nullptr;
  }
  drainCommitLocked(api, sid);
  if (!g_pending_commit.empty()) {
    std::string out = g_pending_commit;
    g_pending_commit.clear();
    return stdStringToJstring(env, out);
  }
  return nullptr;
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_typefree_rime_RimeBridge_nativeSelectCandidateUtf8(
    JNIEnv* env,
    jobject /* thiz */,
    jint index) {
  std::lock_guard<std::mutex> lock(g_mutex);
  RimeApi* api = rime_get_api();
  RimeSessionId sid = ensureSessionLocked(api);
  if (!sid || index < 0) return nullptr;

  g_pending_commit.clear();
  if (!api->select_candidate(sid, static_cast<size_t>(index))) {
    return nullptr;
  }
  drainCommitLocked(api, sid);
  if (!g_pending_commit.empty()) {
    std::string out = g_pending_commit;
    g_pending_commit.clear();
    return stdStringToJByteArray(env, out);
  }
  return nullptr;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_typefree_rime_RimeBridge_nativeCommitComposition(
    JNIEnv* env,
    jobject /* thiz */) {
  std::lock_guard<std::mutex> lock(g_mutex);
  RimeApi* api = rime_get_api();
  RimeSessionId sid = ensureSessionLocked(api);
  if (!sid) return nullptr;

  g_pending_commit.clear();
  api->commit_composition(sid);
  drainCommitLocked(api, sid);
  if (!g_pending_commit.empty()) {
    std::string out = g_pending_commit;
    g_pending_commit.clear();
    return stdStringToJstring(env, out);
  }
  return nullptr;
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_typefree_rime_RimeBridge_nativeCommitCompositionUtf8(
    JNIEnv* env,
    jobject /* thiz */) {
  std::lock_guard<std::mutex> lock(g_mutex);
  RimeApi* api = rime_get_api();
  RimeSessionId sid = ensureSessionLocked(api);
  if (!sid) return nullptr;

  g_pending_commit.clear();
  api->commit_composition(sid);
  drainCommitLocked(api, sid);
  if (!g_pending_commit.empty()) {
    std::string out = g_pending_commit;
    g_pending_commit.clear();
    return stdStringToJByteArray(env, out);
  }
  return nullptr;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_typefree_rime_RimeBridge_nativeGetCommit(
    JNIEnv* env,
    jobject /* thiz */) {
  std::lock_guard<std::mutex> lock(g_mutex);
  RimeApi* api = rime_get_api();
  RimeSessionId sid = ensureSessionLocked(api);
  if (sid) {
    drainCommitLocked(api, sid);
  }
  if (g_pending_commit.empty()) return nullptr;
  std::string out = g_pending_commit;
  g_pending_commit.clear();
  return stdStringToJstring(env, out);
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_typefree_rime_RimeBridge_nativeGetCommitUtf8(
    JNIEnv* env,
    jobject /* thiz */) {
  std::lock_guard<std::mutex> lock(g_mutex);
  RimeApi* api = rime_get_api();
  RimeSessionId sid = ensureSessionLocked(api);
  if (sid) {
    drainCommitLocked(api, sid);
  }
  if (g_pending_commit.empty()) return nullptr;
  std::string out = g_pending_commit;
  g_pending_commit.clear();
  return stdStringToJByteArray(env, out);
}

extern "C" JNIEXPORT void JNICALL
Java_com_typefree_rime_RimeBridge_nativeClearComposition(
    JNIEnv* /* env */,
    jobject /* thiz */) {
  std::lock_guard<std::mutex> lock(g_mutex);
  RimeApi* api = rime_get_api();
  RimeSessionId sid = ensureSessionLocked(api);
  g_pending_commit.clear();
  if (sid) {
    api->clear_composition(sid);
  }
}

extern "C" JNIEXPORT void JNICALL
Java_com_typefree_rime_RimeBridge_nativeSetOption(
    JNIEnv* env,
    jobject /* thiz */,
    jstring option,
    jboolean value) {
  std::lock_guard<std::mutex> lock(g_mutex);
  std::string opt = jstringToStdString(env, option);
  bool val = (value == JNI_TRUE);
  RimeApi* api = rime_get_api();
  if (opt == "_temp_incognito") {
    g_temp_incognito = val;
    if (api && g_initialized && g_temp_session_id != 0 && api->find_session(g_temp_session_id)) {
      api->set_option(g_temp_session_id, "_incognito", val ? True : False);
      api->set_option(g_temp_session_id, "enable_user_dict", val ? False : True);
    }
    return;
  }
  if (opt == "_temp_fixed_order") {
    g_temp_fixed_candidate_order = val;
    if (api && g_initialized && g_temp_session_id != 0 && api->find_session(g_temp_session_id)) {
      api->set_option(g_temp_session_id, "fixed_candidate_order", val ? True : False);
    }
    return;
  }
  bool propagateToTempSession = false;
  if (opt == "_incognito") {
    g_incognito = val;
  } else if (opt == "fixed_candidate_order") {
    g_fixed_candidate_order = val;
  } else if (opt == "enable_user_dict") {
    g_enable_user_dict = val;
  } else if (opt == "simplification") {
    g_simplification = val;
    propagateToTempSession = true;
  } else if (opt == "traditionalization") {
    g_traditionalization = val;
    propagateToTempSession = true;
  } else if (opt == "ascii_punct") {
    g_ascii_punct = val;
    propagateToTempSession = true;
  }
  if (api && g_initialized && !opt.empty()) {
    if (g_session_id != 0 && api->find_session(g_session_id)) {
      api->set_option(g_session_id, opt.c_str(), val ? True : False);
    } else {
      RimeSessionId sid = ensureSessionLocked(api);
      if (sid) {
        api->set_option(sid, opt.c_str(), val ? True : False);
      }
    }
    if (propagateToTempSession && g_temp_session_id != 0 && api->find_session(g_temp_session_id)) {
      api->set_option(g_temp_session_id, opt.c_str(), val ? True : False);
    }
  }
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_typefree_rime_RimeBridge_nativeGetOption(
    JNIEnv* env,
    jobject /* thiz */,
    jstring option) {
  std::lock_guard<std::mutex> lock(g_mutex);
  std::string opt = jstringToStdString(env, option);
  if (opt == "_incognito") return g_incognito ? JNI_TRUE : JNI_FALSE;
  if (opt == "fixed_candidate_order") return g_fixed_candidate_order ? JNI_TRUE : JNI_FALSE;
  if (opt == "enable_user_dict") return g_enable_user_dict ? JNI_TRUE : JNI_FALSE;
  if (opt == "simplification") return g_simplification ? JNI_TRUE : JNI_FALSE;
  if (opt == "traditionalization") return g_traditionalization ? JNI_TRUE : JNI_FALSE;
  if (opt == "ascii_punct") return g_ascii_punct ? JNI_TRUE : JNI_FALSE;
  RimeApi* api = rime_get_api();
  RimeSessionId sid = ensureSessionLocked(api);
  if (!sid || opt.empty()) return JNI_FALSE;
  return api->get_option(sid, opt.c_str()) ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_typefree_rime_RimeBridge_nativeSyncUserData(
    JNIEnv* /* env */,
    jobject /* thiz */) {
  std::lock_guard<std::mutex> lock(g_mutex);
  RimeApi* api = rime_get_api();
  if (!api || !g_initialized) return JNI_FALSE;
  destroyProbeSessionLocked(api);
  destroyTempSessionLocked(api);
  if (g_session_id != 0) {
    api->destroy_session(g_session_id);
    g_session_id = 0;
  }
  cleanupCorruptUserDbDirsLocked();
  if (api->deployer_initialize) {
    api->deployer_initialize(nullptr);
  }
#ifdef _WIN32
  bool ok = api->sync_user_data ? (api->sync_user_data() != 0) : false;
  if (ok && api->join_maintenance_thread) {
    api->join_maintenance_thread();
  }
#else
  rime::Deployer& deployer = rime::Service::instance().deployer();
  deployer.RunTask("installation_update");
  rime::UserDictManager mgr(&deployer);
  bool ok = mgr.SynchronizeAll();
  rime::Service::instance().StartService();
#endif
  ensureSessionLocked(api);
  return ok ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT void JNICALL
Java_com_typefree_rime_RimeBridge_nativeFinalize(
    JNIEnv* /* env */,
    jobject /* thiz */) {
  std::lock_guard<std::mutex> lock(g_mutex);
  rime::T9NeuralRescorer::Global().Unload();
  rime::T9NeuralRescorer::SetInspectionPoolSize(0);
  RimeApi* api = rime_get_api();
  if (!api) return;

  destroyProbeSessionLocked(api);
  destroyTempSessionLocked(api);
  if (g_session_id != 0) {
    api->destroy_session(g_session_id);
    g_session_id = 0;
  }
  g_pending_commit.clear();
  if (g_initialized) {
    if (api->join_maintenance_thread) {
      api->join_maintenance_thread();
    }
    api->finalize();
    g_initialized = false;
  }
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_typefree_rime_RimeBridge_nativeGetVersion(
    JNIEnv* env,
    jobject /* thiz */) {
  RimeApi* api = rime_get_api();
  const char* ver = (api && api->get_version) ? api->get_version() : "unknown";
  return stdStringToJstring(env, ver ? ver : "unknown");
}
