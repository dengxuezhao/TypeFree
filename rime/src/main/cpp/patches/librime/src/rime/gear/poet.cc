//
// Copyright RIME Developers
// Distributed under the BSD License
//
// simplistic sentence-making
//
// 2011-10-06 GONG Chen <chen.sst@gmail.com>
//
#include <algorithm>
#include <cstdint>
#include <functional>
#include <rime/candidate.h>
#include <rime/config.h>
#include <rime/dict/vocabulary.h>
#include <rime/gear/grammar.h>
#include <rime/gear/poet.h>
#include <rime/gear/t9_neural_rescorer.h>

namespace rime {

// internal data structure used during the sentence making process.
// the output line of the algorithm is transformed to an<Sentence>.
struct Line {
  // be sure the pointer to predecessor Line object is stable. it works since
  // pointer to values stored in std::map and std::unordered_map are stable.
  const Line* predecessor;
  // as long as the word graph lives, pointers to entries are valid.
  const DictEntry* entry;
  size_t end_pos;
  double weight;
  size_t text_hash;  // for dedup
  double guide_bonus = 0.0;
  uint32_t last_word_hash = 0;

  double rank_weight() const { return weight + guide_bonus; }

  static const Line kEmpty;

  bool empty() const { return !predecessor && !entry; }

  string last_word() const { return entry ? entry->text : string(); }

  struct Components {
    vector<const Line*> lines;

    Components(const Line* line) {
      for (const Line* cursor = line; !cursor->empty();
           cursor = cursor->predecessor) {
        lines.push_back(cursor);
      }
    }

    decltype(lines.crbegin()) begin() const { return lines.crbegin(); }
    decltype(lines.crend()) end() const { return lines.crend(); }
  };

  Components components() const { return Components(this); }

  string context() const {
    // look back 2 words
    return empty() ? string()
           : !predecessor || predecessor->empty()
               ? last_word()
               : predecessor->last_word() + last_word();
  }

  string full_text() const {
    string out;
    out.reserve(32);
    for (const auto* c : components()) {
      if (c->entry) {
        out.append(c->entry->text);
      }
    }
    return out;
  }

  vector<size_t> word_lengths() const {
    vector<size_t> lengths;
    size_t last_end_pos = 0;
    for (const auto* c : components()) {
      lengths.push_back(c->end_pos - last_end_pos);
      last_end_pos = c->end_pos;
    }
    return lengths;
  }
};

const Line Line::kEmpty{nullptr, nullptr, 0, 0.0, 0, 0.0, 0};

inline static Grammar* create_grammar(Config* config) {
  if (auto* grammar = Grammar::Require("grammar")) {
    return grammar->Create(config);
  }
  return nullptr;
}

Poet::Poet(const Language* language, Config* config, Compare compare)
    : language_(language),
      grammar_(create_grammar(config)),
      compare_(compare) {}

Poet::~Poet() {}

bool Poet::CompareWeight(const Line& one, const Line& other) {
  return one.weight < other.weight;
}

// returns true if one is less than other.
bool Poet::LeftAssociateCompare(const Line& one, const Line& other) {
  if (one.weight < other.weight)
    return true;
  if (one.weight == other.weight) {
    auto one_word_lens = one.word_lengths();
    auto other_word_lens = other.word_lengths();
    // less words is more favorable
    if (one_word_lens.size() > other_word_lens.size())
      return true;
    if (one_word_lens.size() == other_word_lens.size()) {
      return std::lexicographical_compare(
          one_word_lens.begin(), one_word_lens.end(), other_word_lens.begin(),
          other_word_lens.end());
    }
  }
  return false;
}

// keep the best line candidate per last phrase
using LineCandidates = hash_map<string, Line>;

template <int N>
static vector<const Line*> find_top_candidates(const LineCandidates& candidates,
                                               Poet::Compare compare) {
  vector<const Line*> top;
  top.reserve(N + 1);
  for (const auto& candidate : candidates) {
    auto pos = std::upper_bound(
        top.begin(), top.end(), &candidate.second,
        [&](const Line* a, const Line* b) { return compare(*b, *a); });  // desc
    if (pos - top.begin() >= N)
      continue;
    top.insert(pos, &candidate.second);
    if (top.size() > N)
      top.pop_back();
  }
  return top;
}

using UpdateLineCandidate = function<void(const Line& candidate)>;

struct BeamSearch {
  using State = LineCandidates;

  static constexpr int kMaxLineCandidates = 7;

  static void Initiate(State& initial_state) {
    initial_state.emplace("", Line::kEmpty);
  }

  static void ForEachCandidate(const State& state,
                               Poet::Compare compare,
                               UpdateLineCandidate update) {
    auto top_candidates =
        find_top_candidates<kMaxLineCandidates>(state, compare);
    for (const auto* candidate : top_candidates) {
      update(*candidate);
    }
  }

  static Line& BestLineToUpdate(State& state, const Line& new_line) {
    const auto& key = new_line.last_word();
    return state[key];
  }

  static const Line& BestLineInState(const State& final_state,
                                     Poet::Compare compare) {
    const Line* best = nullptr;
    for (const auto& candidate : final_state) {
      if (!best || compare(*best, candidate.second)) {
        best = &candidate.second;
      }
    }
    return best ? *best : Line::kEmpty;
  }
};

struct DynamicProgramming {
  using State = Line;

  static void Initiate(State& initial_state) { initial_state = Line::kEmpty; }

  static void ForEachCandidate(const State& state,
                               Poet::Compare compare,
                               UpdateLineCandidate update) {
    update(state);
  }

  static Line& BestLineToUpdate(State& state, const Line& new_line) {
    return state;
  }

  static const Line& BestLineInState(const State& final_state,
                                     Poet::Compare compare) {
    return final_state;
  }
};

template <class Strategy>
an<Sentence> Poet::MakeSentenceWithStrategy(const WordGraph& graph,
                                            size_t total_length,
                                            const string& preceding_text) {
  map<int, typename Strategy::State> states;
  Strategy::Initiate(states[0]);
  for (const auto& sv : graph) {
    size_t start_pos = sv.first;
    if (states.find(start_pos) == states.end())
      continue;
    DLOG(INFO) << "start pos: " << start_pos;
    const auto& source_state = states[start_pos];
    const auto update = [this, &states, &sv, start_pos, total_length,
                         &preceding_text](const Line& candidate) {
      for (const auto& ev : sv.second) {
        size_t end_pos = ev.first;
        if (start_pos == 0 && end_pos == total_length)
          continue;  // exclude single word from the result
        DLOG(INFO) << "end pos: " << end_pos;
        bool is_rear = end_pos == total_length;
        auto& target_state = states[end_pos];
        // extend candidates with dict entries on a valid edge.
        const DictEntryList& entries = ev.second;
        for (const auto& entry : entries) {
          const string& context =
              candidate.empty() ? preceding_text : candidate.context();
          double weight = candidate.weight +
                          Grammar::Evaluate(context, entry->text, entry->weight,
                                            is_rear, grammar_.get());
          Line new_line{&candidate, entry.get(), end_pos, weight};
          Line& best = Strategy::BestLineToUpdate(target_state, new_line);
          if (best.empty() || compare_(best, new_line)) {
            DLOG(INFO) << "updated line ending at " << end_pos
                       << " with text: ..." << new_line.last_word()
                       << " weight: " << new_line.weight;
            best = new_line;
          }
        }
      }
    };
    Strategy::ForEachCandidate(source_state, compare_, update);
  }
  auto found = states.find(total_length);
  if (found == states.end() || found->second.empty())
    return nullptr;
  const Line& best = Strategy::BestLineInState(found->second, compare_);
  auto sentence = New<Sentence>(language_);
  for (const auto* c : best.components()) {
    if (!c->entry)
      continue;
    sentence->Extend(*c->entry, c->end_pos, c->weight);
  }
  return sentence;
}

an<Sentence> Poet::MakeSentence(const WordGraph& graph,
                                size_t total_length,
                                const string& preceding_text) {
  return grammar_ ? MakeSentenceWithStrategy<BeamSearch>(graph, total_length,
                                                         preceding_text)
                  : MakeSentenceWithStrategy<DynamicProgramming>(
                        graph, total_length, preceding_text);
}

namespace {

uint32_t HashWordFast(const string& s) {
  uint32_t h = 2166136261u;
  for (unsigned char c : s) {
    h ^= c;
    h *= 16777619u;
  }
  return h;
}

struct PrecomputedEdgeEntry {
  const DictEntry* entry;
  size_t hash_mult;
  size_t hash_add;
  uint32_t word_hash;
  bool multi_syllable;
};

struct FlatBeam {
  static constexpr size_t kHashCap = 128;  // power of 2, supports beam_width <= 64
  static constexpr size_t kHashMask = kHashCap - 1;

  vector<Line> lines;
  size_t slot_hashes[kHashCap];
  int16_t slot_indices[kHashCap];
  bool initialized = false;

  void EnsureInit(size_t reserve_cap) {
    if (!initialized) {
      lines.reserve(reserve_cap + 1);
      std::fill_n(slot_indices, kHashCap, static_cast<int16_t>(-1));
      initialized = true;
    }
  }

  static size_t HashSlot(size_t h) {
    return ((h * 11400714819323198485ULL) >> 57) & kHashMask;
  }

  void RebuildHash() {
    std::fill_n(slot_indices, kHashCap, static_cast<int16_t>(-1));
    for (size_t i = 0; i < lines.size(); ++i) {
      size_t slot = HashSlot(lines[i].text_hash);
      while (slot_indices[slot] >= 0) {
        slot = (slot + 1) & kHashMask;
      }
      slot_hashes[slot] = lines[i].text_hash;
      slot_indices[slot] = static_cast<int16_t>(i);
    }
  }

  int FindDupIndex(size_t h,
                   bool verify_text = false,
                   const Line* cand_prev = nullptr,
                   const DictEntry* cand_entry = nullptr) const {
    if (lines.empty())
      return -1;
    size_t slot = HashSlot(h);
    string cand_full;
    bool cand_full_built = false;
    while (slot_indices[slot] >= 0) {
      if (slot_hashes[slot] == h) {
        const int idx = static_cast<int>(slot_indices[slot]);
        if (!verify_text || !cand_entry) {
          return idx;
        }
        if (!cand_full_built) {
          cand_full = (cand_prev && !cand_prev->empty())
                          ? (cand_prev->full_text() + cand_entry->text)
                          : cand_entry->text;
          cand_full_built = true;
        }
        if (lines[static_cast<size_t>(idx)].full_text() == cand_full) {
          return idx;
        }
      }
      slot = (slot + 1) & kHashMask;
    }
    return -1;
  }

  void EraseAt(size_t idx) {
    lines.erase(lines.begin() + static_cast<ptrdiff_t>(idx));
    RebuildHash();
  }

  void InsertSorted(const Line& new_line, size_t beam_width) {
    const double nr = new_line.rank_weight();
    auto it = std::upper_bound(
        lines.begin(), lines.end(), nr,
        [](double val, const Line& l) { return val > l.rank_weight(); });
    if (it == lines.end() && lines.size() >= beam_width) {
      return;
    }
    lines.insert(it, new_line);
    if (lines.size() > beam_width) {
      lines.pop_back();
    }
    RebuildHash();
  }
};

size_t CommonUtf8CharPrefixCount(const vector<string>& texts, size_t n) {
  if (n == 0)
    return 0;
  const string& ref = texts[0];
  size_t byte_pos = 0;
  size_t char_count = 0;
  while (byte_pos < ref.size()) {
    const unsigned char b = static_cast<unsigned char>(ref[byte_pos]);
    const size_t char_bytes =
        (b < 0x80) ? 1 : ((b < 0xE0) ? 2 : ((b < 0xF0) ? 3 : 4));
    if (byte_pos + char_bytes > ref.size())
      break;
    for (size_t i = 1; i < n; ++i) {
      if (texts[i].size() < byte_pos + char_bytes ||
          std::memcmp(texts[i].data() + byte_pos, ref.data() + byte_pos,
                      char_bytes) != 0) {
        return char_count;
      }
    }
    byte_pos += char_bytes;
    ++char_count;
  }
  return char_count;
}

}  // namespace

// Make `max_sentences` sentences using beam search and dp on word graph.
//
// There is no strategy because it unconditionally use grammar.
deque<an<Sentence>> Poet::MakeSentences(const WordGraph& graph,
                                        size_t total_length,
                                        const string& preceding_text,
                                        size_t max_sentences,
                                        double cutoff_threshold,
                                        bool diverse_pool,
                                        size_t min_beam_width,
                                        bool neural_t9_anchors) {
  if (total_length == 0) {
    return {};
  }
  size_t beam_width =
      (max_sentences <= 1)
          ? ((total_length >= 20) ? 2 : 4)
          : (std::min)(max_sentences * 3,
                       (std::max)(max_sentences + 4, size_t(8)));  // bounded beam search
  if (diverse_pool) {
    beam_width = (std::min)(
        size_t(64),
        (std::max)({max_sentences * 2, size_t(12), min_beam_width}));
  }
  beam_width = (std::min)(beam_width, size_t(64));

  auto& neural_model = T9NeuralRescorer::Global();
  const bool use_neural_anchors =
      diverse_pool && neural_t9_anchors && total_length >= 13 &&
      neural_model.IsLoaded();
  vector<size_t> cut_milestones;
  if (use_neural_anchors) {
    static constexpr size_t kFixedCuts[] = {8, 17, 27, 38, 50, 64};
    for (size_t c : kFixedCuts) {
      if (c + 5 <= total_length) {
        cut_milestones.push_back(c);
      }
    }
  }
  size_t next_cut_idx = 0;

  const size_t per_last_word_cap =
      (total_length > 10 && diverse_pool &&
       (min_beam_width >= 44 || neural_t9_anchors))
          ? size_t(3)
          : size_t(4);

  vector<FlatBeam> states(total_length + 1);
  states[0].EnsureInit(1);
  states[0].lines.push_back(Line::kEmpty);
  states[0].RebuildHash();

  vector<PrecomputedEdgeEntry> edge_entries;
  vector<string> source_contexts;

  for (const auto& sv : graph) {
    if (sv.first < 0)
      continue;
    size_t start_pos = static_cast<size_t>(sv.first);
    if (start_pos >= total_length)
      continue;

    while (use_neural_anchors && next_cut_idx < cut_milestones.size() &&
           start_pos >= cut_milestones[next_cut_idx]) {
      const size_t cut_pos = cut_milestones[next_cut_idx++];
      const size_t band_hi = (std::min)(total_length - 1, cut_pos + 8);
      const bool is_lt = neural_model.IsLightweight();
      const size_t batch_cap = is_lt ? size_t(72) : size_t(32);
      const size_t keep_per_v = is_lt ? size_t(18) : size_t(12);

      struct CutRef {
        size_t v;
        size_t idx;
      };
      vector<CutRef> refs;
      refs.reserve(batch_cap);
      vector<string> prefix_texts;
      prefix_texts.reserve(batch_cap);

      // Round-robin pick top prefixes across every active cut-crossing vertex
      // v in [cut_pos .. band_hi] so straddling multi-char words never bypass
      // neural pruning.
      for (size_t rank = 0; refs.size() < batch_cap && rank < beam_width;
           ++rank) {
        bool any_added = false;
        for (size_t v = cut_pos; v <= band_hi && refs.size() < batch_cap; ++v) {
          if (rank < states[v].lines.size()) {
            refs.push_back({v, rank});
            prefix_texts.push_back(states[v].lines[rank].full_text());
            any_added = true;
          }
        }
        if (!any_added)
          break;
      }

      if (prefix_texts.size() >= 4) {
        vector<double> lm_scores;
        if (neural_model.ScorePrefixes(preceding_text, prefix_texts,
                                       &lm_scores) &&
            lm_scores.size() >= 2) {
          const size_t n_scored = lm_scores.size();
          const size_t lcp_chars =
              CommonUtf8CharPrefixCount(prefix_texts, n_scored);
          vector<double> non_lcp_neural(n_scored, 0.0);
          vector<size_t> eff_chars(n_scored, 0);
          double best_rate = -1e30;
          bool has_rate = false;
          for (size_t i = 0; i < n_scored; ++i) {
            const size_t total_chars =
                T9NeuralRescorer::CharacterCount(prefix_texts[i]);
            const size_t ec =
                total_chars > lcp_chars ? (total_chars - lcp_chars) : 0;
            eff_chars[i] = ec;
            // Fuse(0, lm_score, ec, true) == lmt9 * lm_score + lent9 * ec
            const double nt = neural_model.Fuse(0.0, lm_scores[i], ec, true);
            non_lcp_neural[i] = nt;
            if (ec > 0) {
              const double rate = nt / static_cast<double>(ec);
              if (!has_rate || rate > best_rate) {
                best_rate = rate;
                has_rate = true;
              }
            }
          }
          if (!has_rate)
            best_rate = 0.0;

          vector<size_t> scored_count_by_v(band_hi - cut_pos + 1, 0);
          for (size_t i = 0; i < n_scored; ++i) {
            const size_t v = refs[i].v;
            const size_t v_off = v - cut_pos;
            const double bonus =
                eff_chars[i] > 0
                    ? (non_lcp_neural[i] -
                       static_cast<double>(eff_chars[i]) * best_rate)
                    : 0.0;
            states[v].lines[refs[i].idx].guide_bonus = bonus;
            ++scored_count_by_v[v_off];
          }

          for (size_t v = cut_pos; v <= band_hi; ++v) {
            const size_t v_off = v - cut_pos;
            const size_t sc = scored_count_by_v[v_off];
            if (sc == 0)
              continue;
            auto& v_lines = states[v].lines;
            if (v_lines.size() > sc) {
              v_lines.resize(sc);
            }
            std::stable_sort(v_lines.begin(), v_lines.end(),
                             [](const Line& a, const Line& b) {
                               return a.rank_weight() > b.rank_weight();
                             });
            if (v_lines.size() > keep_per_v) {
              v_lines.resize(keep_per_v);
            }
            states[v].RebuildHash();
          }
        }
      }
    }

    if (states[start_pos].lines.empty())
      continue;

    const auto& source_lines = states[start_pos].lines;
    source_contexts.resize(source_lines.size());
    for (size_t s_idx = 0; s_idx < source_lines.size(); ++s_idx) {
      if (!source_lines[s_idx].empty()) {
        source_contexts[s_idx] = source_lines[s_idx].context();
      }
    }

    for (const auto& ev : sv.second) {
      if (ev.first <= sv.first)
        continue;
      size_t end_pos = static_cast<size_t>(ev.first);
      if (end_pos > total_length)
        continue;
      if (start_pos == 0 && end_pos == total_length)
        continue;
      const DictEntryList& entries = ev.second;
      if (entries.empty())
        continue;

      edge_entries.clear();
      edge_entries.reserve(entries.size());
      for (const auto& entry : entries) {
        if (!entry)
          continue;
        size_t mult = 1;
        size_t add = 0;
        for (char c : entry->text) {
          mult *= 31;
          add = add * 31 + c;
        }
        edge_entries.push_back({
            entry.get(),
            mult,
            add,
            HashWordFast(entry->text),
            entry->code.size() >= 2,
        });
      }
      if (edge_entries.empty())
        continue;

      bool is_rear = end_pos == total_length;
      auto& target_state = states[end_pos];
      target_state.EnsureInit(beam_width);

      for (size_t s_idx = 0; s_idx < source_lines.size(); ++s_idx) {
        const auto& source_line = source_lines[s_idx];
        const string& context =
            source_line.empty() ? preceding_text : source_contexts[s_idx];

        for (const auto& ep : edge_entries) {
          const DictEntry* entry = ep.entry;
          double weight = source_line.weight +
                          Grammar::Evaluate(context, entry->text, entry->weight,
                                            is_rear, grammar_.get());
          const double next_guide_bonus = source_line.guide_bonus;
          const double new_rank = weight + next_guide_bonus;
          if (target_state.lines.size() >= beam_width &&
              new_rank <= target_state.lines.back().rank_weight()) {
            continue;
          }

          const size_t new_hash =
              source_line.text_hash * ep.hash_mult + ep.hash_add;

          if (diverse_pool) {
            // Verify full text on base-31 UTF-8 hash hits (e.g. "图" 9B BE vs
            // "土" 9C 9F) and validate both dedup and per-last-word quota
            // before mutating target_state so replacements stay atomic.
            const int dup_idx = target_state.FindDupIndex(
                new_hash, true, &source_line, entry);
            if (dup_idx >= 0 &&
                new_rank <= target_state
                                .lines[static_cast<size_t>(dup_idx)]
                                .rank_weight()) {
              continue;
            }
            size_t count = 0;
            size_t worst_idx = 0;
            for (size_t idx = 0; idx < target_state.lines.size(); ++idx) {
              if (static_cast<int>(idx) == dup_idx)
                continue;
              const auto& l = target_state.lines[idx];
              if (l.entry == entry ||
                  (l.last_word_hash == ep.word_hash && l.entry &&
                   l.entry->text == entry->text)) {
                ++count;
                worst_idx = idx;
              }
            }
            if (count >= per_last_word_cap &&
                new_rank <= target_state.lines[worst_idx].rank_weight()) {
              continue;
            }
            if (dup_idx >= 0 && count >= per_last_word_cap) {
              const size_t hi =
                  (std::max)(static_cast<size_t>(dup_idx), worst_idx);
              const size_t lo =
                  (std::min)(static_cast<size_t>(dup_idx), worst_idx);
              target_state.lines.erase(target_state.lines.begin() +
                                       static_cast<ptrdiff_t>(hi));
              target_state.lines.erase(target_state.lines.begin() +
                                       static_cast<ptrdiff_t>(lo));
              target_state.RebuildHash();
            } else if (dup_idx >= 0) {
              target_state.EraseAt(static_cast<size_t>(dup_idx));
            } else if (count >= per_last_word_cap) {
              target_state.EraseAt(worst_idx);
            }
          } else {
            // O(1) dedup by text hash (unloaded baseline path)
            int dup_idx = target_state.FindDupIndex(new_hash);
            if (dup_idx >= 0) {
              if (new_rank >
                  target_state.lines[static_cast<size_t>(dup_idx)]
                      .rank_weight()) {
                target_state.EraseAt(static_cast<size_t>(dup_idx));
              } else {
                continue;
              }
            }
          }

          // At final sentence position (is_rear) when generating diverse T9
          // multi-sentence menus (max_sentences > 3), prevent a single
          // high-weight multi-syllable tail word (e.g. "这份" across 7 colliding
          // prefixes) from monopolizing all output slots over valid competing
          // readings (e.g. "泄愤" in "难以泄愤").
          constexpr size_t kMaxRearLinesPerMultiSyllableTail = 2;
          if (!diverse_pool && is_rear && max_sentences > 3 &&
              ep.multi_syllable) {
            size_t same_tail_count = 0;
            size_t worst_same_tail = 0;
            for (size_t idx = 0; idx < target_state.lines.size(); ++idx) {
              const auto& l = target_state.lines[idx];
              if (l.entry == entry ||
                  (l.last_word_hash == ep.word_hash && l.entry &&
                   l.entry->text == entry->text)) {
                ++same_tail_count;
                worst_same_tail = idx;
              }
            }
            if (same_tail_count >= kMaxRearLinesPerMultiSyllableTail) {
              if (new_rank > target_state.lines[worst_same_tail].rank_weight()) {
                target_state.EraseAt(worst_same_tail);
              } else {
                continue;
              }
            }
          }

          Line new_line{&source_line,   entry,                     end_pos,
                        weight,         new_hash,                  next_guide_bonus,
                        ep.word_hash};
          target_state.InsertSorted(new_line, beam_width);
        }
      }
    }
  }

  const auto& final_lines = states[total_length].lines;
  if (final_lines.empty())
    return {};

  deque<an<Sentence>> results;
  double last_weight;
  double acceleration = 1.0 - 1.0 / (double)max_sentences;
  for (size_t i = 0; i < final_lines.size() && i < max_sentences; ++i) {
    const auto& candidate = final_lines[i];
    double cur_weight = candidate.weight;
    if (i > 0 && !diverse_pool) {
      // idea: if the current sentence is, on average, not too rare when
      // compared to last sentence, we should consider it too
      if (fabs(cur_weight - last_weight) / fabs(last_weight) >
          cutoff_threshold) {
        break;
      }
      // but don't deviate too far from the first weight by accelerating
      // the cutoff threshold. cutoff_threshold becomes
      // ~0.36*cutoff_threshold after N candidates are added.
      cutoff_threshold *= acceleration;
    }
    last_weight = cur_weight;
    auto sentence = New<Sentence>(language_);
    for (const auto* c : candidate.components()) {
      if (!c->entry)
        continue;
      sentence->Extend(*c->entry, c->end_pos, c->weight);
    }
    results.emplace_back(sentence);
  }
  return results;
}

}  // namespace rime
