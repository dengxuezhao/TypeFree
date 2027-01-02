//
// Copyright RIME Developers
// Distributed under the BSD License
//
// Script translator
//
// 2011-07-10 GONG Chen <chen.sst@gmail.com>
//
#include <algorithm>
#include <stack>
#include <cmath>
#include <boost/algorithm/string/join.hpp>
#include <boost/range/adaptor/reversed.hpp>
#include <rime/common.h>
#include <rime/composition.h>
#include <rime/candidate.h>
#include <rime/config.h>
#include <rime/context.h>
#include <rime/engine.h>
#include <rime/language.h>
#include <rime/schema.h>
#include <rime/translation.h>
#include <rime/algo/syllabifier.h>
#include <rime/dict/corrector.h>
#include <rime/dict/dictionary.h>
#include <rime/dict/user_dictionary.h>
#include <rime/gear/poet.h>
#include <rime/gear/t9_neural_rescorer.h>
#include <rime/gear/script_translator.h>
#include <rime/gear/translator_commons.h>

// static const char* quote_left = "\xef\xbc\x88";
// static const char* quote_right = "\xef\xbc\x89";

namespace rime {

namespace {

struct SyllabifyTask {
  const Code& code;
  const SyllableGraph& graph;
  size_t target_pos;
  function<void(SyllabifyTask* task,
                size_t depth,
                size_t current_pos,
                size_t next_pos)>
      push;
  function<void(SyllabifyTask* task, size_t depth)> pop;
};

static bool syllabify_dfs(SyllabifyTask* task,
                          size_t depth,
                          size_t current_pos) {
  if (depth == task->code.size()) {
    return current_pos == task->target_pos;
  }
  SyllableId syllable_id = task->code.at(depth);
  auto z = task->graph.edges.find(current_pos);
  if (z == task->graph.edges.end())
    return false;
  // favor longer spellings
  for (const auto& y : boost::adaptors::reverse(z->second)) {
    size_t end_vertex_pos = y.first;
    if (end_vertex_pos > task->target_pos)
      continue;
    auto x = y.second.find(syllable_id);
    if (x != y.second.end()) {
      task->push(task, depth, current_pos, end_vertex_pos);
      if (syllabify_dfs(task, depth + 1, end_vertex_pos))
        return true;
      task->pop(task, depth);
    }
  }
  return false;
}

}  // anonymous namespace

class ScriptSyllabifier : public PhraseSyllabifier {
 public:
  ScriptSyllabifier(ScriptTranslator* translator,
                    Corrector* corrector,
                    const string& input,
                    size_t start)
      : translator_(translator),
        input_(input),
        start_(start),
        syllabifier_(translator->delimiters(),
                     translator->enable_completion(),
                     translator->strict_spelling(),
                     translator->canonicalizer()) {
    if (corrector) {
      syllabifier_.EnableCorrection(corrector);
    }
  }

  virtual Spans Syllabify(const Phrase* phrase);
  size_t BuildSyllableGraph(Prism& prism);
  string GetPreeditString(const Phrase& cand) const;
  string GetOriginalSpelling(const Phrase& cand) const;
  bool IsCorrection(const Code& code, size_t code_length) const;

  const SyllableGraph& syllable_graph() const { return syllable_graph_; }
  const string& input() const { return input_; }

 protected:
  ScriptTranslator* translator_;
  string input_;
  size_t start_;
  Syllabifier syllabifier_;
  SyllableGraph syllable_graph_;
};

class ScriptTranslation : public Translation {
 public:
  ScriptTranslation(ScriptTranslator* translator,
                    Corrector* corrector,
                    Poet* poet,
                    const string& input,
                    size_t start,
                    size_t end_of_input,
                    int max_sentences,
                    double sentence_cutoff_threshold)
      : translator_(translator),
        poet_(poet),
        start_(start),
        end_of_input_(end_of_input),
        syllabifier_(
            New<ScriptSyllabifier>(translator, corrector, input, start)),
        enable_correction_(corrector),
        max_sentences_(max_sentences),
        sentence_cutoff_threshold_(sentence_cutoff_threshold) {
    set_exhausted(true);
  }
  bool Evaluate(Dictionary* dict, UserDictionary* user_dict);
  virtual bool Next();
  virtual an<Candidate> Peek();

 protected:
  bool CheckEmpty();
  bool IsNormalSpelling() const;
  bool PrepareCandidate();
  template <class QueryResult>
  void EnrollEntries(map<int, DictEntryList>& entries_by_end_pos,
                     const an<QueryResult>& query_result);
  WordGraph PrepareForMakingSentence(Dictionary* dict,
                                     UserDictionary* user_dict,
                                     bool neural_t9_tiered = false);
  an<Sentence> MakeSentence(Dictionary* dict, UserDictionary* user_dict);
  deque<an<Sentence>> MakeSentences(Dictionary* dict,
                                    UserDictionary* user_dict);

  ScriptTranslator* translator_;
  Poet* poet_;
  size_t start_;
  size_t end_of_input_;
  an<ScriptSyllabifier> syllabifier_;

  an<DictEntryCollector> phrase_;
  an<UserDictEntryCollector> user_phrase_;
  deque<an<Sentence>> sentences_;

  an<Phrase> candidate_ = nullptr;
  size_t candidate_index_ = 0;
  enum CandidateSource {
    kUninitialized,
    kUserPhrase,
    kSysPhrase,
    kSentence,
  };
  CandidateSource candidate_source_ = kUninitialized;

  DictEntryCollector::reverse_iterator phrase_iter_;
  UserDictEntryCollector::reverse_iterator user_phrase_iter_;

  const size_t max_corrections_ = 4;
  size_t correction_count_ = 0;
  int max_sentences_ = 1;
  double sentence_cutoff_threshold_ = 0.1;

  bool enable_correction_;
};

// ScriptTranslator implementation

ScriptTranslator::ScriptTranslator(const Ticket& ticket)
    : Translator(ticket), Memory(ticket), TranslatorOptions(ticket) {
  if (!engine_)
    return;
  if (Config* config = engine_->schema()->config()) {
    // Script translators are sentence-making by default. An explicit false
    // always wins, including custom shape-code configurations.
    neural_sentence_ = true;
    config->GetBool(name_space_ + "/enable_sentence", &neural_sentence_);
    string schema_id = engine_->schema()->schema_id(), prism;
    config->GetString(name_space_ + "/prism", &prism);
    neural_t9_ = schema_id.rfind("t9", 0) == 0 || prism.rfind("t9", 0) == 0;
    config->GetBool(name_space_ + "/neural_rescore_t9", &neural_t9_);
    config->GetInt(name_space_ + "/neural_rescore_pool_size", &neural_pool_size_);
    config->GetInt(name_space_ + "/spelling_hints", &spelling_hints_);
    config->GetInt(name_space_ + "/max_word_length", &max_word_length_);
    config->GetInt(name_space_ + "/core_word_length", &core_word_length_);
    config->GetBool(name_space_ + "/always_show_comments",
                    &always_show_comments_);
    config->GetBool(name_space_ + "/enable_correction", &enable_correction_);
    if (!config->GetBool(name_space_ + "/enable_word_completion",
                         &enable_word_completion_)) {
      enable_word_completion_ = enable_completion_;
    }
    config->GetInt(name_space_ + "/max_homophones", &max_homophones_);
    config->GetInt(name_space_ + "/max_span_homophones",
                   &max_span_homophones_);
    config->GetInt(name_space_ + "/max_single_char_span_homophones",
                   &max_single_char_span_homophones_);
    poet_.reset(new Poet(language(), config));
    if (an<ConfigList> rules = config->GetList(name_space_ + "/canonicalize")) {
      the<Projection> canonicalizer(new Projection());
      if (canonicalizer->Load(rules)) {
        canonicalizer_ = std::move(canonicalizer);
      }
    }
  }
  if (enable_correction_) {
    if (auto* corrector = Corrector::Require("corrector")) {
      corrector_.reset(corrector->Create(ticket));
    }
  }
}

int ScriptTranslator::neural_pool_size() const {
  if (!neural_sentence_) return 0;
  int requested = (std::max)(neural_pool_size_, T9NeuralRescorer::InspectionPoolSize());
  if (requested > 0) return (std::min)(32, (std::max)(neural_t9_ ? 24 : 16, requested));
  return T9NeuralRescorer::Global().IsLoaded() ? (neural_t9_ ? 32 : 16) : 0;
}

an<Translation> ScriptTranslator::Query(const string& input,
                                        const Segment& segment) {
  if (!dict_ || !dict_->loaded())
    return nullptr;
  if (!segment.HasAnyTagIn(tags_))
    return nullptr;
  DLOG(INFO) << "input = '" << input << "', [" << segment.start << ", "
             << segment.end << ")";

  FinishSession();

  bool enable_user_dict =
      user_dict_ && user_dict_->loaded() && !IsUserDictDisabledFor(input) &&
      !(engine_ && engine_->context() &&
        (engine_->context()->get_option("fixed_candidate_order") ||
         engine_->context()->get_option("_incognito")));

  size_t end_of_input = engine_->context()->input().length();
  // the translator should survive translations it creates
  auto result = New<ScriptTranslation>(
      this, corrector_.get(), poet_.get(), input, segment.start, end_of_input,
      max_sentences_, sentence_cutoff_threshold_);
  if (!result || !result->Evaluate(
                     dict_.get(), enable_user_dict ? user_dict_.get() : NULL)) {
    return nullptr;
  }
  auto deduped = New<DistinctTranslation>(result);
  if (contextual_suggestions_) {
    return poet_->ContextualWeighted(deduped, input, segment.start, this);
  }
  return deduped;
}

int ScriptTranslator::core_word_length() const {
  if (max_word_length_ <= 0) {
    return core_word_length_;
  }
  return (std::min)(core_word_length_, max_word_length_);
}

static bool exceed_upperlimit(int length, int upper_limit) {
  return upper_limit > 0 && length > upper_limit;
}

bool ScriptTranslator::SaveCommitEntry(CommitEntry& commit_entry) {
  if (exceed_upperlimit(commit_entry.Length(), max_word_length())) {
    UpdateElements(commit_entry);
  } else {
    commit_entry.Save();
  }
  return true;
}

bool ScriptTranslator::ConcatenatePhrases(CommitEntry& commit_entry,
                                          const vector<an<Phrase>>& phrases) {
  const int kCoreWordLength = core_word_length();
  const int n = phrases.size();
  for (int i = 0; i < n; ++i) {
    int cur_len = 0;
    int j = i;
    for (; j < n; ++j) {
      commit_entry.AppendPhrase(phrases.at(j));
      cur_len += phrases.at(j)->code().size();
      if (kCoreWordLength <= 0 || cur_len > kCoreWordLength) {
        break;
      }
      SaveCommitEntry(commit_entry);
    }
    if (kCoreWordLength > 0) {
      if (j == i) {
        SaveCommitEntry(commit_entry);
      }
      commit_entry.Clear();
    }
  }
  SaveCommitEntry(commit_entry);
  commit_entry.Clear();

  return true;
}

bool ScriptTranslator::ProcessSegmentOnCommit(CommitEntry& commit_entry,
                                              const Segment& seg) {
  auto phrase =
      As<Phrase>(Candidate::GetGenuineCandidate(seg.GetSelectedCandidate()));
  bool recognized = Language::intelligible(phrase, this);
  if (recognized) {
    queue_.push_back(phrase);
  }

  if (!recognized || seg.status >= Segment::kConfirmed) {
    ConcatenatePhrases(commit_entry, queue_);
    queue_.clear();
  }

  return true;
}

string ScriptTranslator::FormatPreedit(const string& preedit) {
  string result = preedit;
  preedit_formatter_.Apply(&result);
  return result;
}

string ScriptTranslator::Spell(const Code& code) {
  string result;
  vector<string> syllables;
  if (!dict_ || !dict_->Decode(code, &syllables) || syllables.empty())
    return result;
  result = boost::algorithm::join(syllables, string(1, delimiters_.at(0)));
  comment_formatter_.Apply(&result);
  return result;
}

string ScriptTranslator::GetPrecedingText(size_t start) const {
  return !contextual_suggestions_ ? string()
         : start > 0 ? engine_->context()->composition().GetTextBefore(start)
                     : engine_->context()->commit_history().latest_text();
}

bool ScriptTranslator::UpdateElements(const CommitEntry& commit_entry) {
  bool update_elements = false;
  // avoid updating single character entries within a phrase which is
  // composed with single characters only
  if (commit_entry.elements.size() > 1) {
    for (const DictEntry* e : commit_entry.elements) {
      if (e->code.size() > 1) {
        update_elements = true;
        break;
      }
    }
  }
  if (update_elements) {
    for (const DictEntry* e : commit_entry.elements) {
      user_dict_->UpdateEntry(*e, 0);
    }
  }
  return true;
}

bool ScriptTranslator::Memorize(const CommitEntry& commit_entry) {
  UpdateElements(commit_entry);
  user_dict_->UpdateEntry(commit_entry, 1);
  return true;
}

// ScriptSyllabifier implementation

Spans ScriptSyllabifier::Syllabify(const Phrase* phrase) {
  Spans result;
  vector<size_t> vertices;
  vertices.push_back(start_);
  SyllabifyTask task{
      phrase->code(), syllable_graph_, phrase->end() - start_,
      [&](SyllabifyTask* task, size_t depth, size_t current_pos,
          size_t next_pos) { vertices.push_back(start_ + next_pos); },
      [&](SyllabifyTask* task, size_t depth) { vertices.pop_back(); }};
  if (syllabify_dfs(&task, 0, phrase->start() - start_)) {
    result.set_vertices(std::move(vertices));
  }
  return result;
}

size_t ScriptSyllabifier::BuildSyllableGraph(Prism& prism) {
  return (size_t)syllabifier_.BuildSyllableGraph(input_, prism,
                                                 &syllable_graph_);
}

bool ScriptSyllabifier::IsCorrection(const Code& code,
                                     size_t code_length) const {
  vector<bool> path_attributes;
  path_attributes.reserve(8);

  SyllabifyTask task{
      code, syllable_graph_, code_length,
      // push
      [&](SyllabifyTask* task, size_t depth, size_t current_pos,
          size_t next_pos) {
        auto id = task->code[depth];

        auto start_iter = syllable_graph_.edges.find(current_pos);
        if (start_iter != syllable_graph_.edges.end()) {
          auto end_iter = start_iter->second.find(next_pos);
          if (end_iter != start_iter->second.end()) {
            auto prop_iter = end_iter->second.find(id);
            if (prop_iter != end_iter->second.end()) {
              path_attributes.push_back(prop_iter->second.is_correction);
              return;
            }
          }
        }
        // edge not found
        path_attributes.push_back(false);
      },
      // pop
      [&](SyllabifyTask* task, size_t depth) { path_attributes.pop_back(); }};

  if (syllabify_dfs(&task, 0, 0)) {
    for (bool is_correction : path_attributes) {
      if (is_correction)
        return true;
    }
  }
  return false;
}

string ScriptSyllabifier::GetPreeditString(const Phrase& cand) const {
  const auto& delimiters = translator_->delimiters();
  std::stack<size_t> lengths;
  string output;
  SyllabifyTask task{cand.matching_code(), syllable_graph_, cand.end() - start_,
                     [&](SyllabifyTask* task, size_t depth, size_t current_pos,
                         size_t next_pos) {
                       size_t len = output.length();
                       if (depth > 0 && len > 0 &&
                           delimiters.find(output[len - 1]) == string::npos) {
                         output += delimiters.at(0);
                       }
                       output +=
                           input_.substr(current_pos, next_pos - current_pos);
                       lengths.push(len);
                     },
                     [&](SyllabifyTask* task, size_t depth) {
                       output.resize(lengths.top());
                       lengths.pop();
                     }};
  if (syllabify_dfs(&task, 0, cand.start() - start_)) {
    return translator_->FormatPreedit(output);
  } else {
    return string();
  }
}

string ScriptSyllabifier::GetOriginalSpelling(const Phrase& cand) const {
  if (translator_ &&
      static_cast<int>(cand.code().size()) <= translator_->spelling_hints()) {
    return translator_->Spell(cand.code());
  }
  return string();
}

template <class Ptr, class Iter>
static bool has_exact_match_phrase(Ptr ptr, Iter iter, size_t consumed) {
  return ptr && iter->first == consumed && !iter->second.exhausted() &&
         iter->second.Peek()->IsExactMatch();
}

namespace {

size_t CountAbbrevOnlyGraphPositions(const SyllableGraph& syllable_graph) {
  size_t abbrev_only = 0;
  for (const auto& idx_kv : syllable_graph.indices) {
    if (idx_kv.first >= syllable_graph.interpreted_length)
      continue;
    bool has_normal = false;
    for (const auto& sp_kv : idx_kv.second) {
      for (const auto* props : sp_kv.second) {
        if (props && props->type == kNormalSpelling) {
          has_normal = true;
          break;
        }
      }
      if (has_normal)
        break;
    }
    if (!has_normal)
      ++abbrev_only;
  }
  return abbrev_only;
}

}  // namespace

// ScriptTranslation implementation

bool ScriptTranslation::Evaluate(Dictionary* dict, UserDictionary* user_dict) {
  size_t consumed = syllabifier_->BuildSyllableGraph(*dict->prism());
  const auto& syllable_graph = syllabifier_->syllable_graph();
  bool predict_word = translator_->enable_word_completion() &&
                      start_ + consumed == end_of_input_;

  const size_t eval_active_len = syllable_graph.interpreted_length;
  const size_t eval_abbrev_cap_depth =
      (translator_->neural_t9() && translator_->neural_pool_size() > 0 &&
       eval_active_len >= 16 &&
       CountAbbrevOnlyGraphPositions(syllable_graph) >= 12)
          ? size_t(2)
          : size_t(0);
  phrase_ = dict->Lookup(syllable_graph, 0, &translator_->blacklist(),
                         predict_word, 0.0, false, eval_abbrev_cap_depth);
  if (user_dict) {
    const size_t kUnlimitedDepth = 0;
    const size_t kNumSyllablesToPredictWord = 4;
    user_phrase_ =
        user_dict->Lookup(syllable_graph, 0, kUnlimitedDepth,
                          predict_word ? kNumSyllablesToPredictWord : 0);
  }
  if (!phrase_ && !user_phrase_)
    return false;

  if (phrase_)
    phrase_iter_ = phrase_->rbegin();
  if (user_phrase_)
    user_phrase_iter_ = user_phrase_->rbegin();

  auto is_correction_match = [&](auto& iter_pair, size_t len) {
    if (iter_pair.first != len || iter_pair.second.exhausted())
      return false;
    return syllabifier_->IsCorrection(iter_pair.second.Peek()->code, len);
  };

  bool has_reliable_phrase =
      has_exact_match_phrase(phrase_, phrase_iter_, consumed) &&
      !is_correction_match(*phrase_iter_, consumed);

  bool has_reliable_user_phrase =
      has_exact_match_phrase(user_phrase_, user_phrase_iter_, consumed) &&
      !is_correction_match(*user_phrase_iter_, consumed);

  bool has_at_least_two_syllables = syllable_graph.edges.size() >= 2;
  DLOG(INFO) << "consumed: " << consumed
             << ", has_reliable_phrase: " << has_reliable_phrase
             << ", has_reliable_user_phrase: " << has_reliable_user_phrase
             << ", has_at_least_two_syllables: " << has_at_least_two_syllables;
  bool allow_t9_clause_rescore =
      translator_->neural_pool_size() > 0 && translator_->neural_t9() &&
      has_reliable_phrase &&
      T9NeuralRescorer::CharacterCount(phrase_iter_->second.Peek()->text) >= 4;
  // make sentences when there is no exact-matching phrase candidate (or 4+ char T9 collision)
  if (has_at_least_two_syllables &&
      (!has_reliable_phrase || allow_t9_clause_rescore) &&
      !has_reliable_user_phrase) {
    if (translator_->neural_pool_size() || max_sentences_ > 1)
      sentences_ = MakeSentences(dict, user_dict);
    else if (max_sentences_) {
      auto sentence = MakeSentence(dict, user_dict);
      if (sentence)
        sentences_ = {sentence};
      else
        sentences_.clear();
    }
  }

  return !CheckEmpty();
}

bool ScriptTranslation::Next() {
  do {
    if (exhausted())
      return false;
    if (candidate_source_ == kUninitialized) {
      PrepareCandidate();  // to determine candidate_source_
    }
    switch (candidate_source_) {
      case kUninitialized:
        break;
      case kSentence:
        if (!sentences_.empty())
          sentences_.pop_front();
        break;
      case kUserPhrase: {
        UserDictEntryIterator& uter(user_phrase_iter_->second);
        if (!uter.Next()) {
          ++user_phrase_iter_;
        }
      } break;
      case kSysPhrase: {
        DictEntryIterator& iter(phrase_iter_->second);
        if (!iter.Next()) {
          ++phrase_iter_;
        }
      } break;
    }
    candidate_.reset();
    candidate_source_ = kUninitialized;
    if (enable_correction_) {
      // populate next candidate and skip it if it's a correction beyond max
      // numbers.
      if (!PrepareCandidate()) {
        break;
      }
    }
  } while (enable_correction_ &&
           syllabifier_->IsCorrection(candidate_->code(),
                                      candidate_->end() - start_) &&
           // limit the number of correction candidates
           ++correction_count_ > max_corrections_);
  if (!CheckEmpty()) {
    ++candidate_index_;
    return true;
  }
  return false;
}

an<Candidate> ScriptTranslation::Peek() {
  if (candidate_source_ == kUninitialized && !PrepareCandidate()) {
    return nullptr;
  }
  if (candidate_->preedit().empty()) {
    candidate_->set_preedit(syllabifier_->GetPreeditString(*candidate_));
  }
  if (candidate_->comment().empty()) {
    auto spelling = syllabifier_->GetOriginalSpelling(*candidate_);
    if (!spelling.empty() && (translator_->always_show_comments() ||
                              spelling != candidate_->preedit())) {
      candidate_->set_comment(/*quote_left + */ spelling /* + quote_right*/);
    }
  }
  candidate_->set_syllabifier(syllabifier_);
  return candidate_;
}

static bool always_true() {
  return true;
}

template <typename T>
inline static bool prefer_user_phrase(
    T user_phrase_weight,
    T sys_phrase_weight,
    function<bool()> compare_on_tie = always_true) {
  return user_phrase_weight > sys_phrase_weight ||
         (user_phrase_weight == sys_phrase_weight && compare_on_tie());
}

bool ScriptTranslation::PrepareCandidate() {
iter_incremented:
  if (exhausted()) {
    candidate_source_ = kUninitialized;
    candidate_ = nullptr;
    return false;
  }
  if (!sentences_.empty()) {
    candidate_source_ = kSentence;
    candidate_ = sentences_[0];
    return true;
  }
  while (user_phrase_ && user_phrase_iter_ != user_phrase_->rend() &&
         user_phrase_iter_->second.exhausted()) {
    ++user_phrase_iter_;
  }
  while (phrase_ && phrase_iter_ != phrase_->rend() &&
         phrase_iter_->second.exhausted()) {
    ++phrase_iter_;
  }
  if (CheckEmpty()) {
    candidate_source_ = kUninitialized;
    candidate_ = nullptr;
    return false;
  }
  const size_t full_code_length = end_of_input_ - start_;
  size_t user_phrase_code_length = 0;
  if (user_phrase_ && user_phrase_iter_ != user_phrase_->rend()) {
    user_phrase_code_length = user_phrase_iter_->first;
  }
  size_t phrase_code_length = 0;
  if (phrase_ && phrase_iter_ != phrase_->rend()) {
    phrase_code_length = phrase_iter_->first;
  }
  if (user_phrase_code_length > 0 &&
      prefer_user_phrase(
          user_phrase_code_length, phrase_code_length,
          // 編碼長度相同時, 按字典先驗平滑後的校準權重比較
          [this, full_code_length, phrase_code_length]() {
            UserDictEntryIterator& uter = user_phrase_iter_->second;
            DictEntryIterator& iter = phrase_iter_->second;
            const auto& u_entry = uter.Peek();
            const auto& s_entry = iter.Peek();
            bool user_is_correction =
                syllabifier_->IsCorrection(u_entry->code, phrase_code_length);
            bool sys_is_correction =
                syllabifier_->IsCorrection(s_entry->code, phrase_code_length);
            if (user_is_correction || sys_is_correction) {
              return u_entry->weight >= s_entry->weight;
            }
            const bool u_exact = has_exact_match_phrase(
                user_phrase_, user_phrase_iter_, full_code_length);
            const bool s_exact =
                has_exact_match_phrase(phrase_, phrase_iter_, full_code_length);
            // 長詞聯想之前須至少出一個嚴格匹配的候選
            const int kNumExactMatchOnTop = 1;
            if (candidate_index_ < kNumExactMatchOnTop && u_exact != s_exact) {
              return u_exact > s_exact;
            }
            if (u_exact != s_exact) {
              return u_exact ? true : (u_entry->weight >= s_entry->weight);
            }
            return u_entry->weight >= s_entry->weight;
          })) {
    UserDictEntryIterator& uter = user_phrase_iter_->second;
    const auto& entry = uter.Peek();
    DLOG(INFO) << "user phrase '" << entry->text
               << "', code length: " << user_phrase_code_length;
    candidate_source_ = kUserPhrase;
    candidate_ =
        New<Phrase>(translator_->language(),
                    entry->IsPredictiveMatch() ? "completion" : "user_phrase",
                    start_, start_ + user_phrase_code_length, entry);
    candidate_->set_quality(std::exp(entry->weight) +
                            translator_->initial_quality() +
                            (entry->quality_len / full_code_length));
    return true;
  } else if (phrase_code_length > 0) {
    DictEntryIterator& iter = phrase_iter_->second;
    if (iter.exhausted()) {
      ++phrase_iter_;
      goto iter_incremented;
    }
    const auto& entry = iter.Peek();
    DLOG(INFO) << "phrase '" << entry->text
               << "', code length: " << phrase_code_length;
    candidate_source_ = kSysPhrase;
    candidate_ =
        New<Phrase>(translator_->language(),
                    entry->IsPredictiveMatch() ? "completion" : "phrase",
                    start_, start_ + phrase_code_length, entry);
    candidate_->set_quality(std::exp(entry->weight) +
                            translator_->initial_quality() +
                            (entry->quality_len / full_code_length));
    return true;
  } else {
    candidate_source_ = kUninitialized;
    candidate_ = nullptr;
    return false;
  }
}

bool ScriptTranslation::CheckEmpty() {
  set_exhausted((!phrase_ || phrase_iter_ == phrase_->rend()) &&
                (!user_phrase_ || user_phrase_iter_ == user_phrase_->rend()));
  return exhausted();
}

template <class QueryResult>
void ScriptTranslation::EnrollEntries(
    map<int, DictEntryList>& entries_by_end_pos,
    const an<QueryResult>& query_result) {
  if (query_result) {
    for (auto& y : *query_result) {
      DictEntryList& homophones = entries_by_end_pos[y.first];
      while (homophones.size() < translator_->max_homophones() &&
             !y.second.exhausted()) {
        homophones.push_back(y.second.Peek());
        if (!y.second.Next())
          break;
      }
    }
  }
}

namespace {

struct CodeBucketCount {
  Code code;
  size_t count;
};

struct TieredSpanLimits {
  bool enabled = false;
  size_t active_len = 0;
  size_t per_code_single_cap = 0;
  size_t per_code_multi_cap = 0;
  size_t single_char_cap = 0;
  size_t two_char_cap = 0;
  size_t exact_multi3_cap = 0;
  const char* raw_input = nullptr;
  size_t raw_input_len = 0;
};

void EnrollMergedHomophones(map<int, DictEntryList>& entries_by_end_pos,
                            size_t start_pos,
                            const an<UserDictEntryCollector>& user_result,
                            const an<DictEntryCollector>& sys_result,
                            size_t max_homophones,
                            size_t max_span_homophones = 0,
                            size_t max_single_char_span_homophones = 0,
                            const TieredSpanLimits* tiered = nullptr) {
  if (max_homophones == 0 && (!tiered || !tiered->enabled))
    return;

  if (tiered && tiered->enabled) {
    const size_t per_single_code = tiered->per_code_single_cap;
    const size_t per_multi_code = tiered->per_code_multi_cap;
    const size_t single_cap = tiered->single_char_cap;
    const size_t regular_span_cap = tiered->two_char_cap;
    const size_t total_span_cap =
        tiered->two_char_cap + tiered->exact_multi3_cap;

    auto enroll_tiered_span = [&](size_t end_pos,
                                  DictEntryList& homophones,
                                  UserDictEntryIterator* uter,
                                  DictEntryIterator* iter) {
      const size_t span_len = end_pos > start_pos ? (end_pos - start_pos) : 0;
      bool span_has_locked_or_delim = false;
      if (tiered->raw_input && start_pos < end_pos) {
        const size_t scan_hi = (std::min)(end_pos, tiered->raw_input_len);
        for (size_t p = start_pos; p < scan_hi; ++p) {
          const char ch = tiered->raw_input[p];
          if (ch == '\'' || ch == ' ' || (ch >= 'a' && ch <= 'z') ||
              (ch >= 'A' && ch <= 'Z')) {
            span_has_locked_or_delim = true;
            break;
          }
        }
      }
      vector<CodeBucketCount> code_counts;
      code_counts.reserve(total_span_cap);
      size_t single_enrolled = 0;
      size_t regular_enrolled = 0;
      size_t abbrev_enrolled = 0;
      size_t exact_multi3_enrolled = 0;
      size_t post_regular_skips = 0;
      const size_t max_multi3_cap =
          span_len >= 5 ? tiered->exact_multi3_cap : size_t(0);
      const size_t eff_total_cap = regular_span_cap + max_multi3_cap;
      const bool strict_interior_span =
          tiered->active_len >= 10 && end_pos < tiered->active_len;
      const size_t interior_abbrev_cap =
          strict_interior_span ? size_t(2) : regular_span_cap;

      auto find_code_count = [&code_counts](const Code& c) -> size_t* {
        for (auto& kv : code_counts) {
          if (kv.code == c)
            return &kv.count;
        }
        return nullptr;
      };

      // Returns true when the current reading chunk (or its length tier) is
      // saturated so sys DictEntryIterator can skip the rest of the chunk in O(1).
      auto try_enroll = [&](const an<DictEntry>& entry) -> bool {
        if (!entry || homophones.size() >= eff_total_cap)
          return true;
        const size_t syll_count = entry->code.size();
        const bool is_single = syll_count <= 1;
        const double min_normal_qlen =
            syll_count >= 4
                ? static_cast<double>(span_len) * 0.55
                : static_cast<double>(span_len);
        const bool is_full_normal =
            entry->IsExactMatch() && span_len > 0 &&
            (span_has_locked_or_delim ||
             entry->quality_len + 1e-6 >= min_normal_qlen);
        const bool is_exact_multi3 =
            syll_count >= 3 && span_len >= 5 && is_full_normal;
        if (!is_full_normal && abbrev_enrolled >= interior_abbrev_cap) {
          return true;
        }
        if (is_single && single_enrolled >= single_cap)
          return true;
        if (is_exact_multi3) {
          if (regular_enrolled >= regular_span_cap &&
              exact_multi3_enrolled >= max_multi3_cap) {
            return true;
          }
        } else {
          if (regular_enrolled >= regular_span_cap) {
            ++post_regular_skips;
            return true;
          }
        }
        const size_t code_cap = is_single ? per_single_code : per_multi_code;
        size_t* cnt_ptr = find_code_count(entry->code);
        if (cnt_ptr && *cnt_ptr >= code_cap)
          return true;
        for (const auto& existing : homophones) {
          if (existing && existing->text == entry->text)
            return false;
        }
        homophones.push_back(entry);
        if (!is_full_normal) {
          ++abbrev_enrolled;
        }
        if (is_single) {
          ++single_enrolled;
          ++regular_enrolled;
        } else if (is_exact_multi3 && regular_enrolled >= regular_span_cap) {
          ++exact_multi3_enrolled;
        } else {
          ++regular_enrolled;
        }
        if (cnt_ptr) {
          ++(*cnt_ptr);
          return *cnt_ptr >= code_cap ||
                 (!is_full_normal && abbrev_enrolled >= interior_abbrev_cap) ||
                 (is_single && single_enrolled >= single_cap) ||
                 (!is_exact_multi3 && regular_enrolled >= regular_span_cap);
        }
        code_counts.push_back({entry->code, 1});
        return 1 >= code_cap ||
               (!is_full_normal && abbrev_enrolled >= interior_abbrev_cap) ||
               (is_single && single_enrolled >= single_cap) ||
               (!is_exact_multi3 && regular_enrolled >= regular_span_cap);
      };

      while (homophones.size() < eff_total_cap &&
             (regular_enrolled < regular_span_cap ||
              (exact_multi3_enrolled < max_multi3_cap &&
               post_regular_skips < 16)) &&
             ((uter && !uter->exhausted()) || (iter && !iter->exhausted()))) {
        const bool take_user =
            uter && !uter->exhausted() &&
            (!iter || iter->exhausted() ||
             uter->Peek()->weight >= iter->Peek()->weight);
        if (take_user) {
          try_enroll(uter->Peek());
          if (!uter->Next())
            uter = nullptr;
        } else {
          if (try_enroll(iter->Peek())) {
            if (!iter->SkipCurrentChunk())
              iter = nullptr;
          } else {
            if (!iter->Next())
              iter = nullptr;
          }
        }
      }
    };

    if (user_result) {
      for (auto& u_kv : *user_result) {
        const int end_pos = static_cast<int>(u_kv.first);
        DictEntryList& homophones = entries_by_end_pos[end_pos];
        UserDictEntryIterator& uter = u_kv.second;
        const bool has_sys =
            sys_result && sys_result->find(u_kv.first) != sys_result->end();
        DictEntryIterator* iter_ptr =
            has_sys ? &(*sys_result)[u_kv.first] : nullptr;
        enroll_tiered_span(u_kv.first, homophones, &uter, iter_ptr);
      }
    }
    if (sys_result) {
      for (auto& s_kv : *sys_result) {
        if (user_result && user_result->find(s_kv.first) != user_result->end())
          continue;
        const int end_pos = static_cast<int>(s_kv.first);
        DictEntryList& homophones = entries_by_end_pos[end_pos];
        DictEntryIterator& iter = s_kv.second;
        enroll_tiered_span(s_kv.first, homophones, nullptr, &iter);
      }
    }
    return;
  }

  if (max_span_homophones > max_homophones) {
    const size_t per_code_cap = max_homophones;
    const size_t span_cap = max_span_homophones;
    const size_t single_char_cap =
        max_single_char_span_homophones > 0
            ? (std::min)(max_single_char_span_homophones, span_cap)
            : (std::max)(per_code_cap, (span_cap + 1) / 2);

    auto enroll_span = [per_code_cap, span_cap, single_char_cap](
                           DictEntryList& homophones,
                           UserDictEntryIterator* uter,
                           DictEntryIterator* iter) {
      vector<CodeBucketCount> code_counts;
      code_counts.reserve(span_cap);
      size_t single_char_enrolled = 0;

      auto find_code_count = [&code_counts](const Code& c) -> size_t* {
        for (auto& kv : code_counts) {
          if (kv.code == c)
            return &kv.count;
        }
        return nullptr;
      };

      // Returns true when the entry's reading bucket (or single-char span budget)
      // is saturated so a sys DictEntryIterator can skip the rest of its chunk
      // and partial-sort remaining chunks without linear entry-by-entry iteration.
      auto try_enroll = [&](const an<DictEntry>& entry) -> bool {
        if (!entry || homophones.size() >= span_cap)
          return true;
        const bool is_single_syll = entry->code.size() <= 1;
        if (is_single_syll && single_char_enrolled >= single_char_cap)
          return true;
        size_t* cnt_ptr = find_code_count(entry->code);
        if (cnt_ptr && *cnt_ptr >= per_code_cap)
          return true;
        for (const auto& existing : homophones) {
          if (existing && existing->text == entry->text)
            return false;
        }
        homophones.push_back(entry);
        if (is_single_syll)
          ++single_char_enrolled;
        if (cnt_ptr) {
          ++(*cnt_ptr);
          return *cnt_ptr >= per_code_cap ||
                 (is_single_syll && single_char_enrolled >= single_char_cap);
        }
        code_counts.push_back({entry->code, 1});
        return 1 >= per_code_cap ||
               (is_single_syll && single_char_enrolled >= single_char_cap);
      };

      while (homophones.size() < span_cap &&
             ((uter && !uter->exhausted()) || (iter && !iter->exhausted()))) {
        const bool take_user =
            uter && !uter->exhausted() &&
            (!iter || iter->exhausted() ||
             uter->Peek()->weight >= iter->Peek()->weight);
        if (take_user) {
          try_enroll(uter->Peek());
          if (!uter->Next())
            uter = nullptr;
        } else {
          if (try_enroll(iter->Peek())) {
            if (!iter->SkipCurrentChunk())
              iter = nullptr;
          } else {
            if (!iter->Next())
              iter = nullptr;
          }
        }
      }
    };

    if (user_result) {
      for (auto& u_kv : *user_result) {
        const int end_pos = static_cast<int>(u_kv.first);
        DictEntryList& homophones = entries_by_end_pos[end_pos];
        UserDictEntryIterator& uter = u_kv.second;
        const bool has_sys =
            sys_result && sys_result->find(u_kv.first) != sys_result->end();
        DictEntryIterator* iter_ptr =
            has_sys ? &(*sys_result)[u_kv.first] : nullptr;
        enroll_span(homophones, &uter, iter_ptr);
      }
    }
    if (sys_result) {
      for (auto& s_kv : *sys_result) {
        if (user_result && user_result->find(s_kv.first) != user_result->end())
          continue;
        const int end_pos = static_cast<int>(s_kv.first);
        DictEntryList& homophones = entries_by_end_pos[end_pos];
        DictEntryIterator& iter = s_kv.second;
        enroll_span(homophones, nullptr, &iter);
      }
    }
    return;
  }

  auto append_unique = [max_homophones](DictEntryList& dest,
                                        const an<DictEntry>& entry) {
    if (!entry || dest.size() >= max_homophones)
      return;
    for (const auto& existing : dest) {
      if (existing && existing->text == entry->text)
        return;
    }
    dest.push_back(entry);
  };

  if (user_result) {
    for (auto& u_kv : *user_result) {
      const int end_pos = static_cast<int>(u_kv.first);
      DictEntryList& homophones = entries_by_end_pos[end_pos];
      UserDictEntryIterator& uter = u_kv.second;
      const bool has_sys =
          sys_result && sys_result->find(u_kv.first) != sys_result->end();
      if (!has_sys) {
        while (homophones.size() < max_homophones && !uter.exhausted()) {
          append_unique(homophones, uter.Peek());
          if (!uter.Next())
            break;
        }
        continue;
      }
      DictEntryIterator& iter = (*sys_result)[u_kv.first];
      while (homophones.size() < max_homophones &&
             (!uter.exhausted() || !iter.exhausted())) {
        if (uter.exhausted()) {
          append_unique(homophones, iter.Peek());
          iter.Next();
        } else if (iter.exhausted()) {
          append_unique(homophones, uter.Peek());
          uter.Next();
        } else if (uter.Peek()->weight >= iter.Peek()->weight) {
          append_unique(homophones, uter.Peek());
          uter.Next();
        } else {
          append_unique(homophones, iter.Peek());
          iter.Next();
        }
      }
    }
  }

  if (sys_result) {
    for (auto& s_kv : *sys_result) {
      if (user_result && user_result->find(s_kv.first) != user_result->end())
        continue;
      const int end_pos = static_cast<int>(s_kv.first);
      DictEntryList& homophones = entries_by_end_pos[end_pos];
      DictEntryIterator& iter = s_kv.second;
      while (homophones.size() < max_homophones && !iter.exhausted()) {
        append_unique(homophones, iter.Peek());
        if (!iter.Next())
          break;
      }
    }
  }
}

}  // namespace

namespace {

bool HasAbbrevOnlyLastPosition(const SyllableGraph& syllable_graph) {
  if (syllable_graph.interpreted_length == 0)
    return false;
  auto it = syllable_graph.indices.find(syllable_graph.interpreted_length - 1);
  if (it == syllable_graph.indices.end())
    return false;
  for (const auto& sp_kv : it->second) {
    for (const auto* props : sp_kv.second) {
      if (props && props->type == kNormalSpelling)
        return false;
    }
  }
  return true;
}

}  // namespace

WordGraph ScriptTranslation::PrepareForMakingSentence(
    Dictionary* dict,
    UserDictionary* user_dict,
    bool neural_t9_tiered) {
  const int kMaxSyllablesForUserPhraseQuery = 5;
  const auto& syllable_graph = syllabifier_->syllable_graph();
  map<size_t, an<UserDictEntryCollector>> user_graph_results;
  if (user_dict) {
    user_dict->LookupGraph(syllable_graph, kMaxSyllablesForUserPhraseQuery,
                           &user_graph_results);
  }
  size_t max_homophones =
      translator_->max_homophones() > 0
          ? static_cast<size_t>(translator_->max_homophones())
          : 0;
  size_t max_span_homophones =
      translator_->max_span_homophones() > 0
          ? static_cast<size_t>(translator_->max_span_homophones())
          : 0;
  size_t max_single_char_span_homophones =
      translator_->max_single_char_span_homophones() > 0
          ? static_cast<size_t>(translator_->max_single_char_span_homophones())
          : 0;
  bool skip_interior_abbrev = false;
  size_t max_abbrev_dfs_depth = 0;
  TieredSpanLimits tiered;
  if (max_span_homophones > max_homophones) {
    const size_t active_len = (std::max)(syllable_graph.interpreted_length,
                                         end_of_input_ - start_);
    // Note: syllabifier_->input() is already the local segment slice [0..len),
    // matching syllable_graph's 0-based start_pos / end_pos coordinates.
    const string& full_inp = syllabifier_->input();
    const char* slice_ptr = full_inp.empty() ? nullptr : full_inp.data();
    const size_t slice_len = full_inp.size();
    bool has_locked_or_delim = false;
    if (slice_ptr) {
      const size_t scan_hi =
          (std::min)(slice_len, syllable_graph.interpreted_length);
      for (size_t p = 0; p < scan_hi; ++p) {
        const char ch = slice_ptr[p];
        if (ch == '\'' || ch == ' ' || (ch >= 'a' && ch <= 'z') ||
            (ch >= 'A' && ch <= 'Z')) {
          has_locked_or_delim = true;
          break;
        }
      }
    }
    if (active_len > 20 ||
        (neural_t9_tiered && active_len > 10 && !has_locked_or_delim)) {
      skip_interior_abbrev = true;
    }
    const size_t abbrev_only_pos =
        (active_len >= 12) ? CountAbbrevOnlyGraphPositions(syllable_graph) : 0;
    if (abbrev_only_pos >= 12 && active_len >= 16 &&
        translator_->neural_t9() && translator_->neural_pool_size() > 0) {
      max_abbrev_dfs_depth = 2;
    }
    if (abbrev_only_pos >= 10) {
      if (active_len >= 20) {
        max_homophones = 1;
        max_span_homophones = 1;
        max_single_char_span_homophones = 1;
      } else {
        max_span_homophones = (std::min)(max_span_homophones, size_t(2));
        max_single_char_span_homophones =
            max_single_char_span_homophones > 0
                ? (std::min)(max_single_char_span_homophones, size_t(1))
                : size_t(1);
      }
    } else if (neural_t9_tiered && active_len <= 90) {
      tiered.enabled = true;
      tiered.active_len = active_len;
      tiered.raw_input = slice_ptr;
      tiered.raw_input_len = slice_len;
      if (active_len > 56) {
        tiered.per_code_single_cap = 2;
        tiered.per_code_multi_cap = 3;
        tiered.single_char_cap = 6;
        tiered.two_char_cap = 12;
        tiered.exact_multi3_cap = 6;
      } else if (active_len > 38) {
        tiered.per_code_single_cap = 3;
        tiered.per_code_multi_cap = 4;
        tiered.single_char_cap = 9;
        tiered.two_char_cap = 18;
        tiered.exact_multi3_cap = 6;
      } else if (active_len > 26) {
        tiered.per_code_single_cap = 4;
        tiered.per_code_multi_cap = 5;
        tiered.single_char_cap = 12;
        tiered.two_char_cap = 22;
        tiered.exact_multi3_cap = 8;
      } else {
        tiered.per_code_single_cap = 5;
        tiered.per_code_multi_cap = 6;
        tiered.single_char_cap = 16;
        tiered.two_char_cap = 30;
        tiered.exact_multi3_cap = 10;
      }
    } else if (active_len > 48) {
      max_homophones = 1;
      max_span_homophones = 1;
      max_single_char_span_homophones = 0;
    } else if (active_len > 36) {
      max_span_homophones = (std::min)(max_span_homophones, size_t(5));
      max_single_char_span_homophones =
          max_single_char_span_homophones > 0
              ? (std::min)(max_single_char_span_homophones, size_t(2))
              : size_t(2);
    }
  }
  WordGraph graph;
  for (const auto& x : syllable_graph.edges) {
    auto& same_start_pos = graph[x.first];
    auto u_it = user_graph_results.find(x.first);
    const an<UserDictEntryCollector> user_res =
        (u_it != user_graph_results.end()) ? u_it->second : nullptr;
    const an<DictEntryCollector> sys_res = dict->Lookup(
        syllable_graph, x.first, &translator_->blacklist(), false, 0.0,
        skip_interior_abbrev, max_abbrev_dfs_depth);
    EnrollMergedHomophones(same_start_pos, x.first, user_res, sys_res,
                           max_homophones, max_span_homophones,
                           max_single_char_span_homophones, &tiered);
  }
  return graph;
}

deque<an<Sentence>> ScriptTranslation::MakeSentences(
    Dictionary* dict,
    UserDictionary* user_dict) {
  const auto& syllable_graph = syllabifier_->syllable_graph();
  size_t effective_max_sentences = max_sentences_;
  const size_t active_len = (std::max)(syllable_graph.interpreted_length,
                                       end_of_input_ - start_);
  const size_t abbrev_only_pos =
      (active_len >= 2) ? CountAbbrevOnlyGraphPositions(syllable_graph) : 0;
  if (translator_->max_span_homophones() > translator_->max_homophones()) {
    if (active_len >= 12 && abbrev_only_pos >= 10) {
      effective_max_sentences =
          (active_len >= 20) ? 1 : (std::min)(effective_max_sentences, size_t(2));
    } else if (active_len > 48) {
      effective_max_sentences = 1;
    } else if (active_len > 36) {
      effective_max_sentences = (std::min)(effective_max_sentences, size_t(3));
    }
  }
  const string preceding_text = translator_->GetPrecedingText(start_);
  bool has_t9_rail_lock = false;
  // Only suppress cross-utterance commit_history when start_ == 0; when
  // start_ > 0, GetPrecedingText(start_) is the in-composition confirmed prefix
  // and syllabifier_->input() is already the 0-based local segment slice.
  if (start_ == 0 && translator_->neural_t9()) {
    const string& full_inp = syllabifier_->input();
    const size_t scan_hi =
        (std::min)(full_inp.size(), syllable_graph.interpreted_length);
    for (size_t p = 0; p < scan_hi; ++p) {
      const char ch = full_inp[p];
      if (ch == '\'' || (ch >= 'a' && ch <= 'z') || (ch >= 'A' && ch <= 'Z')) {
        has_t9_rail_lock = true;
        break;
      }
    }
  }
  const string neural_preceding_text =
      has_t9_rail_lock ? string() : preceding_text;
  const bool skip_pure_initial_word_override =
      !translator_->neural_t9() && preceding_text.empty() &&
      syllable_graph.interpreted_length <= 6 &&
      abbrev_only_pos == syllable_graph.interpreted_length;
  int pool_size = translator_->neural_pool_size();
  size_t min_beam_width = 0;
  const bool abbrev_tail_pos = HasAbbrevOnlyLastPosition(syllable_graph);
  bool allow_t9_anchors = true;
  if (pool_size > 0 && T9NeuralRescorer::InspectionPoolSize() <= 0) {
    if (translator_->neural_t9()) {
      if ((active_len >= 12 && abbrev_only_pos >= 10) || active_len > 90 ||
          (abbrev_tail_pos && active_len >= 5)) {
        pool_size = 0;
      } else if (active_len > 56) {
        pool_size = (std::min)(pool_size, 14);
        min_beam_width = 32;
      } else if (active_len > 38) {
        pool_size = (std::min)(pool_size, 18);
        min_beam_width = 44;
      } else if (active_len > 26) {
        pool_size = (std::min)(pool_size, 24);
        min_beam_width = 56;
      } else {
        pool_size = (std::min)(pool_size, 32);
        min_beam_width = 64;
      }
    } else if (skip_pure_initial_word_override || abbrev_only_pos >= 10 ||
               active_len > 48) {
      pool_size = 0;
    } else if (abbrev_tail_pos && active_len >= 5) {
      pool_size =
          (std::min)(pool_size, (abbrev_only_pos >= 3 || active_len > 20) ? 4 : 5);
    } else if (abbrev_only_pos >= 3) {
      pool_size = (std::min)(pool_size, active_len > 20 ? 4 : 6);
    } else if (active_len > 34) {
      pool_size = (std::min)(pool_size, 4);
    } else if (active_len > 22) {
      pool_size = (std::min)(pool_size, 7);
    } else {
      pool_size = (std::min)(pool_size, 10);
    }
  } else if (pool_size > 0 && translator_->neural_t9()) {
    min_beam_width = 64;
  }
  const bool neural_t9_tiered = translator_->neural_t9() && pool_size > 0;
  WordGraph graph = PrepareForMakingSentence(dict, user_dict, neural_t9_tiered);
  if (pool_size) effective_max_sentences = pool_size;
  auto sentences =
      poet_->MakeSentences(graph, syllable_graph.interpreted_length,
                           neural_preceding_text,
                           effective_max_sentences, sentence_cutoff_threshold_,
                           pool_size != 0, min_beam_width,
                           neural_t9_tiered && allow_t9_anchors);
  if (pool_size) {
    // Include exact full-span phrases as well as compositional paths. Obtain
    // them directly (not from the graph's per-reading homophone clamp).
    string top_exact_sys_text;
    size_t added_full_span = 0;
    auto add = [&](const auto& entry, bool is_sys) {
      if (!entry->IsExactMatch()) return;
      if (is_sys && top_exact_sys_text.empty()) top_exact_sys_text = entry->text;
      for (const auto& s : sentences) if (s->text() == entry->text) {
        s->set_weight((std::max)(s->weight(), entry->weight));
        if (entry->commit_count >= 10) s->set_type("user_phrase");
        return;
      }
      auto s = New<Sentence>(translator_->language());
      s->Extend(*entry, syllable_graph.interpreted_length, entry->weight);
      if (entry->commit_count >= 10) s->set_type("user_phrase");
      if (neural_t9_tiered && allow_t9_anchors && syllable_graph.interpreted_length >= 13) {
        sentences.insert(sentences.begin() + static_cast<ptrdiff_t>(added_full_span), s);
      } else {
        sentences.push_back(s);
      }
      ++added_full_span;
    };
    const bool skip_full_span_interior_abbrev =
        active_len > 20 &&
        translator_->max_span_homophones() > translator_->max_homophones();
    if (phrase_ && phrase_->find(syllable_graph.interpreted_length) != phrase_->end()) {
      auto sys = dict->Lookup(syllable_graph, 0, &translator_->blacklist(), false,
                              0.0, skip_full_span_interior_abbrev);
      if (sys) {
        auto it = sys->find(syllable_graph.interpreted_length);
        if (it != sys->end()) for (int n=0; n<pool_size && !it->second.exhausted(); ++n, it->second.Next()) add(it->second.Peek(), true);
      }
    }
    if (user_dict && user_phrase_ &&
        user_phrase_->find(syllable_graph.interpreted_length) != user_phrase_->end()) {
      auto users = user_dict->Lookup(syllable_graph, 0, 0, 0);
      if (users) {
        auto it = users->find(syllable_graph.interpreted_length);
        if (it != users->end()) for (int n=0; n<pool_size && !it->second.exhausted(); ++n, it->second.Next()) add(it->second.Peek(), false);
      }
    }
    if (neural_t9_tiered && allow_t9_anchors && syllable_graph.interpreted_length >= 13) {
      // Preserve Poet's neural-anchor rank_weight ordering while keeping any
      // explicit high-commit user_phrase pinned at the front.
      std::stable_partition(sentences.begin(), sentences.end(), [](const auto& s) {
        return s->type() == "user_phrase";
      });
    } else {
      std::stable_sort(sentences.begin(), sentences.end(), [](const auto& a, const auto& b) {
        if ((a->type()=="user_phrase") != (b->type()=="user_phrase")) return a->type()=="user_phrase";
        return a->weight()>b->weight();
      });
    }
    if (sentences.size()>size_t(pool_size)) sentences.resize(pool_size);
    const size_t keep_cap =
        T9NeuralRescorer::InspectionPoolSize() > 0
            ? static_cast<size_t>(pool_size)
            : (std::max)(size_t(1), static_cast<size_t>(max_sentences_));
    const bool apply_short_cutoff =
        !translator_->neural_t9() && syllable_graph.interpreted_length < 10;
    const double cutoff_log =
        (apply_short_cutoff && sentence_cutoff_threshold_ > 0.0)
            ? std::log(sentence_cutoff_threshold_)
            : -1e9;
    bool rescored_by_model = false;
    auto& model = T9NeuralRescorer::Global();
    if (model.IsLoaded() && !skip_pure_initial_word_override) {
      vector<string> texts; vector<double> scores;
      for (const auto& s : sentences) texts.push_back(s->text());
      if (model.Score(neural_preceding_text, texts, &scores)) {
        vector<std::pair<an<Sentence>, double>> ranked;
        for (size_t i=0; i<scores.size(); ++i) {
          double fused = model.Fuse(
              sentences[i]->weight(), scores[i],
              T9NeuralRescorer::CharacterCount(texts[i]),
              translator_->neural_t9());
          if (translator_->neural_t9() && preceding_text.empty() &&
              !top_exact_sys_text.empty() && texts[i] == top_exact_sys_text) {
            fused += 2.5;
          }
          ranked.push_back({sentences[i], fused});
        }
        std::stable_sort(ranked.begin(), ranked.end(), [](const auto& a, const auto& b) {
          if ((a.first->type()=="user_phrase") != (b.first->type()=="user_phrase")) return a.first->type()=="user_phrase";
          return a.second>b.second;
        });
        auto tail = sentences;
        sentences.clear();
        for (size_t i = 0; i < ranked.size() && sentences.size() < keep_cap; ++i) {
          if (i == 0 || ranked[i].first->type() == "user_phrase" ||
              ranked[i].second >= ranked[0].second + cutoff_log) {
            sentences.push_back(ranked[i].first);
          }
        }
        for (size_t i = scores.size(); i < tail.size() && sentences.size() < keep_cap; ++i) {
          sentences.push_back(tail[i]);
        }
        rescored_by_model = true;
      }
    }
    if (!rescored_by_model && !sentences.empty()) {
      const double top_w = sentences[0]->weight();
      size_t keep = 1;
      while (keep < sentences.size() && keep < keep_cap &&
             (sentences[keep]->type() == "user_phrase" ||
              sentences[keep]->weight() >= top_w + cutoff_log)) {
        ++keep;
      }
      sentences.resize(keep);
    }
    for (size_t i = 0; i < sentences.size(); ++i) {
      sentences[i]->set_quality(translator_->initial_quality() + 1e-3 -
                                static_cast<double>(i) * 1e-5);
    }
  }
  for (auto& sentence : sentences) {
    sentence->Offset(start_);
    sentence->set_syllabifier(syllabifier_);
  }
  return sentences;
}

an<Sentence> ScriptTranslation::MakeSentence(Dictionary* dict,
                                             UserDictionary* user_dict) {
  const auto& syllable_graph = syllabifier_->syllable_graph();
  WordGraph graph = PrepareForMakingSentence(dict, user_dict);
  if (auto sentence =
          poet_->MakeSentence(graph, syllable_graph.interpreted_length,
                              translator_->GetPrecedingText(start_))) {
    sentence->Offset(start_);
    sentence->set_syllabifier(syllabifier_);
    return sentence;
  }
  return nullptr;
}

}  // namespace rime
