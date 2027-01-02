// SPDX-License-Identifier: BSD-3-Clause
#ifndef RIME_T9_NEURAL_RESCORER_H_
#define RIME_T9_NEURAL_RESCORER_H_
#include <rime_api.h>
#include <memory>
#include <string>
#include <vector>

namespace rime {
// Serialized with librime by the JNI process mutex. Callers outside JNI must
// provide equivalent serialization (including Load/Unload versus Score).
class RIME_DLL T9NeuralRescorer {
 public:
  static T9NeuralRescorer& Global();
  T9NeuralRescorer();
  ~T9NeuralRescorer();
  T9NeuralRescorer(const T9NeuralRescorer&) = delete;
  T9NeuralRescorer& operator=(const T9NeuralRescorer&) = delete;
  bool Load(const std::string& path) noexcept;
  void Unload() noexcept;
  bool IsLoaded() const { return bool(model_); }
  // Returns false on a resource limit or malformed UTF-8; caller keeps Rime order.
  // Only the admitted prefix of candidates is scored; callers keep the tail.
  // Scores omit the shared candidate prefix (an identical additive constant).
  bool Score(const std::string& preceding, const std::vector<std::string>& texts,
             std::vector<double>* log_probs) const;
  bool ScorePrefixes(const std::string& preceding,
                     const std::vector<std::string>& texts,
                     std::vector<double>* log_probs) const;
  bool IsLightweight() const;
  double Fuse(double rime_score, double lm_score, size_t chars, bool t9 = true) const;
  void ClearCache() const;
  size_t LastComputedNodes() const;
  static size_t CharacterCount(const std::string& text);
  static void SetInspectionPoolSize(int size);
  static int InspectionPoolSize();
 private:
  bool ScoreInternal(const std::string& preceding,
                     const std::vector<std::string>& texts,
                     std::vector<double>* log_probs,
                     size_t max_texts) const;
  struct Model;
  std::unique_ptr<Model> model_;
};
}  // namespace rime
#endif
