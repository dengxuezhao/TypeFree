//
// Copyright RIME Developers
// Distributed under the BSD License
//
// 2011-10-30 GONG Chen <chen.sst@gmail.com>
//
#include <algorithm>
#include <cfloat>
#include <cmath>
#include <mutex>
#include <boost/algorithm/string.hpp>
#include <boost/scope_exit.hpp>
#include <rime/common.h>
#include <rime/language.h>
#include <rime/schema.h>
#include <rime/service.h>
#include <rime/ticket.h>
#include <rime/algo/dynamics.h>
#include <rime/algo/syllabifier.h>
#include <rime/algo/strings.h>
#include <rime/dict/db.h>
#include <rime/dict/table.h>
#include <rime/dict/user_dictionary.h>
#include <rime/dict/vocabulary.h>

namespace rime {

struct DfsState {
  size_t depth_limit;
  size_t predict_word_from_depth;
  TickCount present_tick;
  Table* table = nullptr;
  Code code;
  vector<double> credibility;
  vector<double> quality_len;
  hash_map<int, DictEntryList> query_result;
  an<DbAccessor> accessor;
  const map<string, UserDbValue>* mem_entries = nullptr;
  map<string, UserDbValue>::const_iterator mem_iter;
  UserDbValue current_val;
  bool has_unpacked_val = false;
  string key;
  string value;

  size_t depth() const { return code.size(); }

  bool IsExactMatch(const string& prefix) {
    return boost::starts_with(key, prefix + '\t');
  }
  bool IsPrefixMatch(const string& prefix) {
    return boost::starts_with(key, prefix);
  }
  void RecruitEntry(size_t pos,
                    hash_map<string, SyllableId>* syllabary = nullptr);
  bool NextEntry() {
    if (mem_entries) {
      if (mem_iter == mem_entries->end()) {
        key.clear();
        value.clear();
        has_unpacked_val = false;
        return false;
      }
      key = mem_iter->first;
      current_val = mem_iter->second;
      has_unpacked_val = true;
      ++mem_iter;
      return true;
    }
    has_unpacked_val = false;
    if (!accessor->GetNextRecord(&key, &value)) {
      key.clear();
      value.clear();
      return false;  // reached the end
    }
    return true;
  }
  bool ForwardScan(const string& prefix) {
    if (mem_entries) {
      mem_iter = mem_entries->lower_bound(prefix);
      return NextEntry();
    }
    if (!accessor->Jump(prefix)) {
      return false;
    }
    return NextEntry();
  }
  bool Backdate(const string& prefix) {
    DLOG(INFO) << "backdate; prefix: " << prefix;
    if (mem_entries) {
      mem_iter = mem_entries->begin();
      return NextEntry();
    }
    if (!accessor->Reset()) {
      LOG(WARNING) << "backdating failed for '" << prefix << "'.";
      return false;
    }
    return NextEntry();
  }
};

namespace {

constexpr double kLogSysWeightScale = 18.420680743952367;  // log(1e8)
// Decay cutoffs for dynamic userdb entries (half-life = 200*ln(2) ≈ 138.6 ticks):
// - OOV user-coined phrases remain active down to dee >= 0.35 (~210 ticks).
// - In-dictionary entries already exist in the static table with calibrated corpus
//   priors, so they only override/boost static priors when recent evidence is
//   genuinely active (dee >= 0.90, i.e., recent pick or multi-pick habit).
constexpr double kMinActiveOovUserDbDee = 0.35;
constexpr double kMinActiveInDictUserDbDee = 0.90;
constexpr double kOovPriorProb = 1e-5;         // ~1,000 on 1e8 system dict scale
constexpr double kSinglePickMassGain = 5e-5;   // ~5,000 tie-break mass on 1e8 scale
constexpr double kConfirmedHabitOnset = 1.75;  // requires >= 2 recent picks above bg
constexpr double kHabitCubicMassGain = 2.5e-2;
constexpr double kMaxLearnedMassProb = 5.0;

std::mutex g_userdb_gen_mutex;
hash_map<const Db*, uint64_t> g_userdb_generation;

uint64_t GetDbGeneration(const Db* db) {
  if (!db)
    return 0;
  std::lock_guard<std::mutex> lock(g_userdb_gen_mutex);
  return g_userdb_generation[db];
}

uint64_t BumpDbGeneration(const Db* db) {
  if (!db)
    return 0;
  std::lock_guard<std::mutex> lock(g_userdb_gen_mutex);
  return ++g_userdb_generation[db];
}

void CleanupDbGenerationIfUnique(const an<Db>& db) {
  if (!db || db.use_count() > 2)
    return;
  std::lock_guard<std::mutex> lock(g_userdb_gen_mutex);
  g_userdb_generation.erase(db.get());
}

bool LookupTablePriorLogWeight(Table* table,
                               const Code& code,
                               const string& text,
                               double* log_weight) {
  if (!table || !table->IsOpen() || code.empty() || !log_weight) {
    return false;
  }
  TableAccessor accessor = table->QueryPhrases(code);
  if (accessor.exhausted()) {
    return false;
  }
  const bool has_extra = code.size() > Code::kIndexCodeMaxLength;
  const size_t expected_extra =
      has_extra ? (code.size() - Code::kIndexCodeMaxLength) : 0;
  bool matched = false;
  double best_entry_weight = -DBL_MAX;
  do {
    if (has_extra) {
      const table::Code* extra = accessor.extra_code();
      if (!extra || extra->size != expected_extra ||
          !std::equal(extra->begin(), extra->end(),
                      code.begin() + Code::kIndexCodeMaxLength)) {
        continue;
      }
    }
    const table::Entry* ent = accessor.entry();
    if (ent && table->GetEntryText(*ent) == text) {
      const double w = static_cast<double>(ent->weight);
      if (!matched || w > best_entry_weight) {
        best_entry_weight = w;
        matched = true;
      }
      if (!has_extra) {
        break;
      }
    }
  } while (accessor.Next());
  if (!matched) {
    return false;
  }
  *log_weight = best_entry_weight - kLogSysWeightScale;
  return true;
}

bool ComputeBayesianPosteriorLogWeight(Table* table,
                                       const Code& code,
                                       const string& text,
                                       int commits,
                                       double decayed_dee,
                                       double* out_log_weight) {
  double sys_log_weight = 0.0;
  const bool has_sys_prior =
      LookupTablePriorLogWeight(table, code, text, &sys_log_weight);
  const double min_dee =
      has_sys_prior ? kMinActiveInDictUserDbDee : kMinActiveOovUserDbDee;
  if (decayed_dee < min_dee) {
    return false;
  }
  const double prior_prob =
      has_sys_prior ? (std::max)(DBL_EPSILON, std::exp(sys_log_weight))
                    : kOovPriorProb;
  const double effective_r =
      (std::min)(static_cast<double>(commits), (std::max)(0.0, decayed_dee));
  // Discount expected natural background recurrence for high-prior function words
  // so steady-state corpus typing does not artificially inflate 1-char particles.
  const double bg_recurrence =
      has_sys_prior ? (std::min)(2.2, 6.0 * prior_prob) : 0.0;
  const double net_r = (std::max)(0.0, effective_r - bg_recurrence);
  const double habit_excess = (std::max)(0.0, net_r - kConfirmedHabitOnset);
  const double learned_delta = (std::min)(
      kMaxLearnedMassProb,
      kSinglePickMassGain * net_r * net_r +
          kHabitCubicMassGain * habit_excess * habit_excess * habit_excess);
  *out_log_weight = std::log(prior_prob + learned_delta);
  return true;
}

}  // namespace

void DfsState::RecruitEntry(size_t pos,
                            hash_map<string, SyllableId>* syllabary) {
  const size_t separator_pos = key.find('\t');
  if (separator_pos == string::npos) {
    return;
  }
  UserDbValue v;
  if (has_unpacked_val) {
    v = current_val;
  } else if (!v.Unpack(value)) {
    return;
  }
  if (v.commits < 0) {
    return;
  }
  if (v.tick == 0) {
    // Static tabledb/stabledb entries never entered userdb decay.
    string packed_val = has_unpacked_val ? v.Pack() : value;
    string full_code;
    auto e = UserDictionary::CreateDictEntry(
        key, packed_val, present_tick, credibility.back(), quality_len.back(),
        syllabary ? &full_code : nullptr);
    if (!e) {
      return;
    }
    if (syllabary) {
      vector<string> syllables =
          strings::split(full_code, " ", strings::SplitBehavior::SkipToken);
      Code numeric_code;
      for (const auto& s : syllables) {
        auto found = syllabary->find(s);
        if (found == syllabary->end()) {
          return;
        }
        numeric_code.push_back(found->second);
      }
      e->code = std::move(numeric_code);
      e->matching_code_size = code.size();
    } else {
      e->code = code;
    }
    query_result[pos].push_back(std::move(e));
    return;
  }

  // Dynamic userdb entry: require at least one direct commit and active dee.
  if (v.commits <= 0) {
    return;
  }
  if (v.tick < present_tick) {
    v.dee = algo::formula_d(0.0, static_cast<double>(present_tick), v.dee,
                            static_cast<double>(v.tick));
  }
  if (v.dee < kMinActiveOovUserDbDee) {
    return;
  }

  Code resolved_code;
  const Code* lookup_code = &code;
  if (syllabary) {
    const string full_code = key.substr(0, separator_pos);
    vector<string> syllables =
        strings::split(full_code, " ", strings::SplitBehavior::SkipToken);
    resolved_code.reserve(syllables.size());
    for (const auto& s : syllables) {
      auto found = syllabary->find(s);
      if (found == syllabary->end()) {
        DLOG(ERROR) << "unrecognized syllable in userdb: " << s;
        return;
      }
      resolved_code.push_back(found->second);
    }
    lookup_code = &resolved_code;
  }

  string entry_text = key.substr(separator_pos + 1);
  double base_log_weight = 0.0;
  if (!ComputeBayesianPosteriorLogWeight(table, *lookup_code, entry_text,
                                         v.commits, v.dee, &base_log_weight)) {
    return;
  }

  auto e = New<DictEntry>();
  e->text = std::move(entry_text);
  e->commit_count = v.commits;
  e->weight = base_log_weight + credibility.back();
  e->quality_len = quality_len.back();
  if (syllabary) {
    e->code = std::move(resolved_code);
    e->matching_code_size = code.size();
  } else {
    e->code = code;
  }
  DLOG(INFO) << "add smoothed user entry at pos " << pos;
  query_result[pos].push_back(std::move(e));
}

// UserDictEntryIterator members

void UserDictEntryIterator::Add(an<DictEntry>&& entry) {
  cache_.push_back(std::move(entry));
}

void UserDictEntryIterator::SetEntries(DictEntryList&& entries) {
  cache_ = std::move(entries);
}

void UserDictEntryIterator::SortRange(size_t start, size_t count) {
  cache_.SortRange(start, count);
}

void UserDictEntryIterator::AddFilter(DictEntryFilter filter) {
  DictEntryFilterBinder::AddFilter(filter);
  // the introduced filter could invalidate the current or even all the
  // remaining entries
  while (!exhausted() && !filter_(Peek())) {
    FindNextEntry();
  }
}

an<DictEntry> UserDictEntryIterator::Peek() {
  if (exhausted()) {
    return nullptr;
  }
  return cache_[index_];
}

bool UserDictEntryIterator::FindNextEntry() {
  if (exhausted()) {
    return false;
  }
  ++index_;
  return !exhausted();
}

bool UserDictEntryIterator::Next() {
  if (!FindNextEntry()) {
    return false;
  }
  while (filter_ && !filter_(Peek())) {
    if (!FindNextEntry()) {
      return false;
    }
  }
  return true;
}

// UserDictionary members

UserDictionary::UserDictionary(const string& name, an<Db> db)
    : name_(name), db_(db) {}

UserDictionary::~UserDictionary() {
  if (loaded()) {
    CommitPendingTransaction();
  }
  CleanupDbGenerationIfUnique(db_);
}

void UserDictionary::Attach(const an<Table>& table, const an<Prism>& prism) {
  table_ = table;
  prism_ = prism;
}

bool UserDictionary::Load() {
  if (!db_ || db_->disabled())
    return false;
  if (!db_->loaded() && !db_->Open()) {
    // try to recover managed db in available work thread
    Deployer& deployer(Service::instance().deployer());
    auto task = DeploymentTask::Require("userdb_recovery_task");
    if (task && Is<Recoverable>(db_) && !deployer.IsWorking()) {
      deployer.ScheduleTask(an<DeploymentTask>(task->Create(db_)));
      deployer.StartWork();
    }
    return false;
  }
  return FetchTickCount() || Initialize();
}

bool UserDictionary::loaded() const {
  return db_ && !db_->disabled() && db_->loaded();
}

bool UserDictionary::readonly() const {
  return db_ && db_->readonly();
}

// this is a one-pass scan for the user db which supports sequential access
// in alphabetical order (of syllables).
// each call to DfsLookup() searches for matching phrases at a given
// start position: current_pos.
// there may be multiple edges that start at current_pos, and ends at different
// positions after current_pos. on each edge, there can be multiple syllables
// the spelling on the edge maps to.
// in order to enable forward scanning and to avoid backdating, our strategy is:
// sort all those syllables from edges that starts at current_pos, so that
// the syllables are in the same alphabetical order as the user db's.
// this having been done by transposing the syllable graph into
// SyllableGraph::index.
// however, in the case of 'shsh' which could be the abbreviation of either
// 'sh(a) sh(i)' or 'sh(a) s(hi) h(ou)',
// we now have to give up the latter path in order to avoid backdating.

// update: 2013-06-25
// to fix the following issue, we have to reintroduce backdating in db scan:
// given aaa=A, b=B, ab=C, derive/^(aa)a$/$1/,
// the input 'aaab' can be either aaa'b=AB or aa'ab=AC.
// note that backdating works only for normal or fuzzy spellings, but not for
// abbreviations such as 'shsh' in the previous example.

void UserDictionary::DfsLookup(const SyllableGraph& syll_graph,
                               size_t current_pos,
                               const string& current_prefix,
                               DfsState* state) {
  auto index = syll_graph.indices.find(current_pos);
  if (index == syll_graph.indices.end()) {
    return;
  }
  DLOG(INFO) << "dfs lookup starts from " << current_pos;
  string prefix;
  for (const auto& spelling : index->second) {
    DLOG(INFO) << "prefix: '" << current_prefix << "'"
               << ", syll_id: " << spelling.first
               << ", num_spellings: " << spelling.second.size();
    state->code.push_back(spelling.first);
    BOOST_SCOPE_EXIT((&state)) {
      state->code.pop_back();
    }
    BOOST_SCOPE_EXIT_END
    if (!TranslateCodeToString(state->code, &prefix))
      continue;
    for (size_t i = 0; i < spelling.second.size(); ++i) {
      auto props = spelling.second[i];
      if (i > 0 && props->type >= kAbbreviation)
        continue;
      state->credibility.push_back(state->credibility.back() +
                                   props->credibility);
      size_t end_pos = props->end_pos;
      // 全碼匹配長度積分
      bool is_normal_spelling = props->type == kNormalSpelling;
      double delta_quality_len =
          (is_normal_spelling ? 1.0 : 0.0) * (end_pos - current_pos);
      state->quality_len.push_back(state->quality_len.back() +
                                   delta_quality_len);
      BOOST_SCOPE_EXIT((&state)) {
        state->credibility.pop_back();
        state->quality_len.pop_back();
      }
      BOOST_SCOPE_EXIT_END
      DLOG(INFO) << "edge: [" << current_pos << ", " << end_pos << ")";
      if (prefix != state->key) {  // 'a b c |d ' > 'a b c \tabracadabra'
        DLOG(INFO) << "forward scanning for '" << prefix << "'.";
        if (!state->ForwardScan(prefix))  // reached the end of db
          continue;
      }
      while (state->IsExactMatch(prefix)) {  // 'b |e ' vs. 'b e \tBe'
        DLOG(INFO) << "match found for '" << prefix << "'.";
        state->RecruitEntry(end_pos);
        if (!state->NextEntry())  // reached the end of db
          break;
      }
      auto next_index = syll_graph.indices.find(end_pos);
      if (next_index == syll_graph.indices.end()) {
        // reached the end of input, predict word if requested
        if (state->predict_word_from_depth != 0 &&
            state->depth() >= state->predict_word_from_depth) {
          while (state->IsPrefixMatch(prefix)) {
            DLOG(INFO) << "prefix match found for '" << prefix << "'.";
            if (syllabary_.empty()) {
              Syllabary syllabary;
              if (!table_->GetSyllabary(&syllabary)) {
                LOG(ERROR) << "failed to get syllabary for user dict: "
                           << name();
                break;
              }
              SyllableId syllable_id = 0;
              for (auto s = syllabary.begin(); s != syllabary.end(); ++s) {
                syllabary_[*s] = syllable_id++;
              }
            }
            state->RecruitEntry(end_pos, &syllabary_);
            if (!state->NextEntry())  // reached the end of db
              break;
          }
        }
      } else {
        // the caller can limit the number of syllables to look up
        if ((!state->depth_limit || state->depth() < state->depth_limit) &&
            state->IsPrefixMatch(prefix)) {  // 'b |e ' vs. 'b e f \tBefore'
          DfsLookup(syll_graph, end_pos, prefix, state);
        }
      }
    }
    if (!state->IsPrefixMatch(current_prefix))  // 'b |' vs. 'g o \tGo'
      return;
    // 'b |e ' vs. 'b y \tBy'
  }
}

static an<UserDictEntryCollector> collect(
    hash_map<int, DictEntryList>* source) {
  auto result = New<UserDictEntryCollector>();
  for (auto& x : *source) {
    (*result)[x.first].SetEntries(std::move(x.second));
  }
  return result;
}

an<UserDictEntryCollector> UserDictionary::Lookup(
    const SyllableGraph& syll_graph,
    size_t start_pos,
    size_t depth_limit,
    size_t predict_word_from_depth,
    double initial_credibility) {
  if (!table_ || !prism_ || !loaded() ||
      start_pos >= syll_graph.interpreted_length)
    return nullptr;
  DfsState state;
  state.depth_limit = depth_limit;
  state.predict_word_from_depth = predict_word_from_depth;
  EnsureActiveIndexLoaded();
  state.present_tick = tick_ + 1;
  state.table = table_.get();
  state.credibility.push_back(initial_credibility);
  state.quality_len.push_back(0.0);
  if (is_user_db_) {
    if (active_entries_.empty())
      return nullptr;
    state.mem_entries = &active_entries_;
    state.mem_iter = active_entries_.begin();
  } else {
    state.accessor = db_->Query("");
    state.accessor->Jump(" ");  // skip metadata
  }
  string prefix;
  DfsLookup(syll_graph, start_pos, prefix, &state);
  if (state.query_result.empty())
    return nullptr;
  // sort each group of homophones by weight
  for (auto& v : state.query_result) {
    auto& entries = v.second;
    entries.Sort();
    if (state.predict_word_from_depth) {
      if (!entries.empty() && entries.front()->IsPredictiveMatch()) {
        DLOG(INFO) << "front entry is predictive match: "
                   << entries.front()->text;
        auto found =
            std::find_if(entries.begin(), entries.end(),
                         [](const auto& e) { return e->IsExactMatch(); });
        if (found != entries.end()) {
          DLOG(INFO) << "rotating exact match entry to front: "
                     << (*found)->text;
          std::rotate(entries.begin(), found, found + 1);
        }
      }
    }
  }
  return collect(&state.query_result);
}

void UserDictionary::LookupGraph(
    const SyllableGraph& syll_graph,
    size_t depth_limit,
    map<size_t, an<UserDictEntryCollector>>* results,
    double initial_credibility) {
  if (!results || !table_ || !prism_ || !loaded())
    return;
  results->clear();
  EnsureActiveIndexLoaded();
  an<DbAccessor> shared_accessor;
  if (is_user_db_) {
    if (active_entries_.empty())
      return;
  } else {
    shared_accessor = db_->Query("");
    if (!shared_accessor)
      return;
  }
  for (const auto& edge_kv : syll_graph.edges) {
    const size_t start_pos = edge_kv.first;
    if (start_pos >= syll_graph.interpreted_length)
      continue;
    DfsState state;
    state.depth_limit = depth_limit;
    state.predict_word_from_depth = 0;
    state.present_tick = tick_ + 1;
    state.table = table_.get();
    state.credibility.push_back(initial_credibility);
    state.quality_len.push_back(0.0);
    if (is_user_db_) {
      state.mem_entries = &active_entries_;
      state.mem_iter = active_entries_.begin();
    } else {
      state.accessor = shared_accessor;
    }
    string prefix;
    DfsLookup(syll_graph, start_pos, prefix, &state);
    if (state.query_result.empty())
      continue;
    for (auto& v : state.query_result) {
      v.second.Sort();
    }
    (*results)[start_pos] = collect(&state.query_result);
  }
}

size_t UserDictionary::LookupWords(UserDictEntryIterator* result,
                                   const string& input,
                                   bool predictive,
                                   size_t limit,
                                   string* resume_key) {
  TickCount present_tick = tick_ + 1;
  size_t len = input.length();
  size_t start = result->cache_size();
  size_t count = 0;
  size_t exact_match_count = 0;
  const string kEnd = "\xff";
  string key;
  string value;
  string full_code;
  auto accessor = db_->Query(input);
  if (!accessor || accessor->exhausted()) {
    if (resume_key)
      *resume_key = kEnd;
    return 0;
  }
  if (resume_key && !resume_key->empty()) {
    if (!accessor->Jump(*resume_key) ||
        !accessor->GetNextRecord(&key, &value)) {
      *resume_key = kEnd;
      return 0;
    }
    DLOG(INFO) << "resume lookup after: " << key;
  }
  string last_key(key);
  while (accessor->GetNextRecord(&key, &value)) {
    DLOG(INFO) << "key : " << key << ", value: " << value;
    bool is_exact_match = (len < key.length() && key[len] == ' ');
    if (!is_exact_match && !predictive) {
      key = last_key;
      break;
    }
    last_key = key;
    auto e = CreateDictEntry(key, value, present_tick, 0.0, len, &full_code);
    if (!e)
      continue;
    e->custom_code = full_code;
    boost::trim_right(full_code);  // remove trailing space a user dict key has
    if (full_code.length() > len) {
      e->comment = "~" + full_code.substr(len);
      e->remaining_code_length = full_code.length() - len;
    }
    result->Add(std::move(e));
    ++count;
    if (is_exact_match)
      ++exact_match_count;
    else if (limit && count >= limit)
      break;
  }
  if (exact_match_count > 0) {
    result->SortRange(start, exact_match_count);
  }
  if (resume_key) {
    *resume_key = key;
    DLOG(INFO) << "resume key reset to: " << *resume_key;
  }
  return count;
}

bool UserDictionary::UpdateEntry(const DictEntry& entry, int commits) {
  return UpdateEntry(entry, commits, "");
}

bool UserDictionary::UpdateEntry(const DictEntry& entry,
                                 int commits,
                                 const string& new_entry_prefix) {
  string code_str(entry.custom_code);
  if (code_str.empty() && !TranslateCodeToString(entry.code, &code_str))
    return false;
  string key(code_str + '\t' + entry.text);
  string value;
  UserDbValue v;
  if (db_->Fetch(key, &value)) {
    v.Unpack(value);
    if (v.tick > tick_) {
      v.tick = tick_;  // fix abnormal timestamp
    }
  } else if (!new_entry_prefix.empty()) {
    key.insert(0, new_entry_prefix);
  }
  if (commits > 0) {
    if (v.commits < 0)
      v.commits = -v.commits;  // revive a deleted item
    v.commits += commits;
    UpdateTickCount(1);
    v.dee = algo::formula_d(commits, (double)tick_, v.dee, (double)v.tick);
  } else if (commits == 0) {
    const double k = 0.1;
    v.dee = algo::formula_d(k, (double)tick_, v.dee, (double)v.tick);
  } else if (commits < 0) {  // mark as deleted
    v.commits = (std::min)(-1, -v.commits);
    v.dee = algo::formula_d(0.0, (double)tick_, v.dee, (double)v.tick);
  }
  v.tick = tick_;
  const bool updated = db_->Update(key, v.Pack());
  if (updated) {
    const uint64_t new_gen = BumpDbGeneration(db_.get());
    if (active_index_valid_ && is_user_db_) {
      if (v.commits <= 0) {
        active_entries_.erase(key);
      } else {
        const TickCount present_tick = tick_ + 1;
        const double d =
            (v.tick != 0 && v.tick < present_tick)
                ? algo::formula_d(0.0, static_cast<double>(present_tick), v.dee,
                                  static_cast<double>(v.tick))
                : v.dee;
        if (v.tick == 0 || d >= kMinActiveOovUserDbDee) {
          active_entries_[key] = v;
        } else {
          active_entries_.erase(key);
        }
      }
      active_index_tick_ = tick_;
      active_index_gen_ = new_gen;
    } else {
      active_index_valid_ = false;
    }
  }
  return updated;
}

bool UserDictionary::UpdateTickCount(TickCount increment) {
  tick_ += increment;
  try {
    const bool ok = db_->MetaUpdate("/tick", std::to_string(tick_));
    if (ok) {
      const uint64_t new_gen = BumpDbGeneration(db_.get());
      if (active_index_valid_) {
        active_index_tick_ = tick_;
        active_index_gen_ = new_gen;
      }
    }
    return ok;
  } catch (...) {
    return false;
  }
}

bool UserDictionary::Initialize() {
  active_index_valid_ = false;
  BumpDbGeneration(db_.get());
  return db_->MetaUpdate("/tick", "0");
}

void UserDictionary::EnsureActiveIndexLoaded() {
  if (!db_ || !loaded())
    return;
  FetchTickCount();
  const uint64_t db_gen = GetDbGeneration(db_.get());
  if (active_index_valid_ && active_index_gen_ == db_gen &&
      active_index_tick_ == tick_) {
    return;
  }
  active_entries_.clear();
  is_user_db_ = UserDbHelper(db_).IsUserDb();
  if (is_user_db_) {
    const TickCount present_tick = tick_ + 1;
    an<DbAccessor> acc = db_->QueryAll();
    if (acc) {
      string k;
      string val;
      while (acc->GetNextRecord(&k, &val)) {
        UserDbValue v;
        if (!v.Unpack(val) || v.commits <= 0)
          continue;
        if (v.tick != 0) {
          const double d =
              (v.tick < present_tick)
                  ? algo::formula_d(0.0, static_cast<double>(present_tick),
                                    v.dee, static_cast<double>(v.tick))
                  : v.dee;
          if (d < kMinActiveOovUserDbDee)
            continue;
        }
        active_entries_.emplace(std::move(k), v);
      }
    }
  }
  active_index_tick_ = tick_;
  active_index_gen_ = db_gen;
  active_index_valid_ = true;
}

bool UserDictionary::FetchTickCount() {
  string value;
  try {
    // an earlier version mistakenly wrote tick count into an empty key
    if (!db_->MetaFetch("/tick", &value) && !db_->Fetch("", &value))
      return false;
    tick_ = std::stoul(value);
    return true;
  } catch (...) {
    // tick_ = 0;
    return false;
  }
}

bool UserDictionary::NewTransaction() {
  auto db = As<Transactional>(db_);
  if (!db)
    return false;
  CommitPendingTransaction();
  transaction_time_ = time(NULL);
  return db->BeginTransaction();
}

bool UserDictionary::RevertRecentTransaction() {
  auto db = As<Transactional>(db_);
  if (!db || !db->in_transaction())
    return false;
  if (time(NULL) - transaction_time_ > 3 /*seconds*/)
    return false;
  if (!db->AbortTransaction())
    return false;
  FetchTickCount();
  active_index_valid_ = false;
  BumpDbGeneration(db_.get());
  return true;
}

bool UserDictionary::CommitPendingTransaction() {
  auto db = As<Transactional>(db_);
  if (db && db->in_transaction()) {
    return db->CommitTransaction();
  }
  return false;
}

bool UserDictionary::TranslateCodeToString(const Code& code, string* result) {
  if (!table_ || !result)
    return false;
  result->clear();
  for (const SyllableId& syllable_id : code) {
    string spelling = rev_syllabary_.count(syllable_id)
                          ? rev_syllabary_[syllable_id]
                          : (rev_syllabary_[syllable_id] =
                                 table_->GetSyllableById(syllable_id));
    if (spelling.empty()) {
      LOG(ERROR) << "Error translating syllable_id '" << syllable_id << "'.";
      result->clear();
      return false;
    }
    *result += spelling;
    *result += ' ';
  }
  return true;
}

// Corresponds to log2(1/T)*200*ln(2) ticks.
constexpr double kDiscardThreshold = 1e-200;

an<DictEntry> UserDictionary::CreateDictEntry(const string& key,
                                              const string& value,
                                              TickCount present_tick,
                                              double credibility,
                                              double quality_len,
                                              string* full_code) {
  an<DictEntry> e;
  size_t separator_pos = key.find('\t');
  if (separator_pos == string::npos)
    return e;
  UserDbValue v;
  if (!v.Unpack(value))
    return e;
  if (v.commits < 0)  // deleted entry
    return e;
  if (v.tick < present_tick)
    v.dee = algo::formula_d(0, (double)present_tick, v.dee, (double)v.tick);
  // tick==0: table/stabledb phrases (custom_phrase.txt etc.) never entered
  // userdb decay. Discard only aged user-history entries.
  if (v.tick != 0 && v.dee <= kDiscardThreshold)
    return e;
  // create!
  e = New<DictEntry>();
  e->text = key.substr(separator_pos + 1);
  e->commit_count = v.commits;
  if (v.tick == 0 && v.commits > 0) {
    // Static tabledb/stabledb entry with an explicit 3rd-column weight:
    // map log(commits) - kS + credibility onto the exact same runtime log-weight
    // scale as DictEntryIterator::Peek() (`dictionary.cc:163-164`, kS = log(1e8))
    // so TableTranslation::Peek() (`exp(e->weight) + initial_quality + 0.5`) calibrates
    // 1:1 against ScriptTranslation (`exp(entry->weight) + initial_quality + 1.0`)
    // without overpowering high-frequency pure Chinese words.
    const double kS = 18.420680743952367;  // log(1e8)
    e->weight = std::log(static_cast<double>(v.commits)) - kS + credibility;
  } else {
    // TODO: argument s not defined...
    double weight = algo::formula_p(0, (double)v.commits / present_tick,
                                    (double)present_tick, v.dee);
    e->weight = log(weight > 0 ? weight : DBL_EPSILON) + credibility;
  }
  e->quality_len = quality_len;
  if (full_code) {
    *full_code = key.substr(0, separator_pos);
  }
  DLOG(INFO) << "text = '" << e->text << "', code_len = " << e->code.size()
             << ", weight = " << e->weight
             << ", quality_len = " << e->quality_len
             << ", commit_count = " << e->commit_count
             << ", present_tick = " << present_tick;
  return e;
}

// UserDictionaryComponent members

UserDictionaryComponent::UserDictionaryComponent() {}

UserDictionary* UserDictionaryComponent::Create(const string& dict_name,
                                                const string& db_class) {
  auto db = db_pool_[dict_name].lock();
  if (!db) {
    auto component = Db::Require(db_class);
    if (!component) {
      LOG(ERROR) << "undefined db class '" << db_class << "'.";
      return NULL;
    }
    db.reset(component->Create(dict_name));
    db_pool_[dict_name] = db;
  }
  return new UserDictionary(dict_name, db);
}

UserDictionary* UserDictionaryComponent::Create(const Ticket& ticket) {
  if (!ticket.schema)
    return NULL;
  Config* config = ticket.schema->config();
  bool enable_user_dict = true;
  config->GetBool(ticket.name_space + "/enable_user_dict", &enable_user_dict);
  if (!enable_user_dict)
    return NULL;
  string dict_name;
  if (config->GetString(ticket.name_space + "/user_dict", &dict_name)) {
    // user specified name
  } else if (config->GetString(ticket.name_space + "/dictionary", &dict_name)) {
    // {dictionary: luna_pinyin.extra} implies {user_dict: luna_pinyin}
    dict_name = Language::get_language_component(dict_name);
  } else {
    LOG(ERROR) << ticket.name_space << "/dictionary not specified in schema '"
               << ticket.schema->schema_id() << "'.";
    return NULL;
  }
  string db_class("userdb");
  if (config->GetString(ticket.name_space + "/db_class", &db_class)) {
    // user specified db class
  }
  // obtain userdb object
  return Create(dict_name, db_class);
}

}  // namespace rime
