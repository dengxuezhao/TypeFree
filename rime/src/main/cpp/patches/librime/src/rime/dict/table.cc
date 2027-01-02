//
// Copyright RIME Developers
// Distributed under the BSD License
//
// 2011-07-02 GONG Chen <chen.sst@gmail.com>
//
#include <cfloat>
#include <cstring>
#include <algorithm>
#include <queue>
#include <utility>
#include <rime/common.h>
#include <rime/algo/syllabifier.h>
#include <rime/dict/table.h>

namespace rime {

const char kTableFormatLatest[] = "Rime::Table/4.0";
const int kTableFormatLowestCompatible = 4.0;

const char kTableFormatPrefix[] = "Rime::Table/";
const size_t kTableFormatPrefixLen = sizeof(kTableFormatPrefix) - 1;

TableAccessor::TableAccessor(const Code& index_code,
                             const List<table::Entry>* list,
                             double credibility,
                             double quality_len)
    : index_code_(index_code),
      entries_(list->at.get()),
      size_(list->size),
      credibility_(credibility),
      quality_len_(quality_len) {}

TableAccessor::TableAccessor(const Code& index_code,
                             const Array<table::Entry>* array,
                             double credibility,
                             double quality_len)
    : index_code_(index_code),
      entries_(array->at),
      size_(array->size),
      credibility_(credibility),
      quality_len_(quality_len) {}

TableAccessor::TableAccessor(const Code& index_code,
                             const table::TailIndex* code_map,
                             double credibility,
                             double quality_len)
    : index_code_(index_code),
      long_entries_(code_map->at),
      size_(code_map->size),
      credibility_(credibility),
      quality_len_(quality_len) {}

bool TableAccessor::exhausted() const {
  if (entries_ || long_entries_) {
    return !(size_ - cursor_);
  }
  return true;
}

size_t TableAccessor::remaining() const {
  if (entries_ || long_entries_) {
    return size_ - cursor_;
  }
  return 0;
}

const table::Entry* TableAccessor::entry() const {
  if (exhausted())
    return NULL;
  if (entries_)
    return &entries_[cursor_];
  else
    return &long_entries_[cursor_].entry;
}

const table::Code* TableAccessor::extra_code() const {
  if (!long_entries_ || cursor_ >= size_)
    return NULL;
  return &long_entries_[cursor_].extra_code;
}

Code TableAccessor::code() const {
  auto extra = extra_code();
  if (!extra) {
    return index_code();
  }
  Code code(index_code());
  for (auto p = extra->begin(); p != extra->end(); ++p) {
    code.push_back(*p);
  }
  return code;
}

bool TableAccessor::Next() {
  if (exhausted())
    return false;
  ++cursor_;
  return !exhausted();
}

bool TableQuery::Advance(SyllableId syllable_id,
                         double credibility,
                         double quality_len,
                         size_t last_pos) {
  if (!Walk(syllable_id)) {
    return false;
  }
  ++level_;
  index_code_.push_back(syllable_id);
  credibility_.push_back(credibility_sum() + credibility);
  quality_len_.push_back(quality_len_sum() + quality_len);
  last_pos_.push_back(last_pos);
  return true;
}

bool TableQuery::Backdate() {
  if (level_ == 0)
    return false;
  --level_;
  if (index_code_.size() > level_) {
    index_code_.pop_back();
    credibility_.pop_back();
    quality_len_.pop_back();
    last_pos_.pop_back();
  }
  return true;
}

void TableQuery::Reset() {
  level_ = 0;
  index_code_.clear();
  credibility_.clear();
  quality_len_.clear();
  last_pos_.clear();
}

inline static bool node_less(const table::TrunkIndexNode& a,
                             const table::TrunkIndexNode& b) {
  return a.key < b.key;
}

static table::TrunkIndexNode* find_node(table::TrunkIndexNode* first,
                                        table::TrunkIndexNode* last,
                                        const SyllableId& key) {
  table::TrunkIndexNode target;
  target.key = key;
  auto it = std::lower_bound(first, last, target, node_less);
  return it == last || key < it->key ? last : it;
}

bool TableQuery::Walk(SyllableId syllable_id) {
  if (level_ == 0) {
    if (!lv1_index_ || syllable_id < 0 ||
        syllable_id >= static_cast<SyllableId>(lv1_index_->size))
      return false;
    auto node = &lv1_index_->at[syllable_id];
    if (!node->next_level)
      return false;
    lv2_index_ = &node->next_level->trunk();
  } else if (level_ == 1) {
    if (!lv2_index_)
      return false;
    auto node = find_node(lv2_index_->begin(), lv2_index_->end(), syllable_id);
    if (node == lv2_index_->end())
      return false;
    if (!node->next_level)
      return false;
    lv3_index_ = &node->next_level->trunk();
  } else if (level_ == 2) {
    if (!lv3_index_)
      return false;
    auto node = find_node(lv3_index_->begin(), lv3_index_->end(), syllable_id);
    if (node == lv3_index_->end())
      return false;
    if (!node->next_level)
      return false;
    lv4_index_ = &node->next_level->tail();
  } else {
    return false;
  }
  return true;
}

inline static Code add_syllable(Code code, SyllableId syllable_id) {
  code.push_back(syllable_id);
  return code;
}

TableAccessor TableQuery::Access(SyllableId syllable_id,
                                 double credibility,
                                 double quality_len) const {
  credibility += credibility_sum();
  quality_len += quality_len_sum();
  if (level_ == 0) {
    if (!lv1_index_ || syllable_id < 0 ||
        syllable_id >= static_cast<SyllableId>(lv1_index_->size))
      return TableAccessor();
    auto node = &lv1_index_->at[syllable_id];
    return TableAccessor(add_syllable(index_code_, syllable_id), &node->entries,
                         credibility, quality_len);
  } else if (level_ == 1 || level_ == 2) {
    auto index = (level_ == 1) ? lv2_index_ : lv3_index_;
    if (!index)
      return TableAccessor();
    auto node = find_node(index->begin(), index->end(), syllable_id);
    if (node == index->end())
      return TableAccessor();
    return TableAccessor(add_syllable(index_code_, syllable_id), &node->entries,
                         credibility, quality_len);
  } else if (level_ == 3) {
    if (!lv4_index_)
      return TableAccessor();
    return TableAccessor(index_code_, lv4_index_, credibility, quality_len);
  }
  return TableAccessor();
}

// string Table::GetString_v1(const table::StringType& x) {
//  return x.str().c_str();
// }

// bool Table::AddString_v1(const string& src, table::StringType* dest,
//                          double /*weight*/) {
//   return CopyString(src, &dest->str());
// }

string Table::GetString(const table::StringType& x) {
  return string_table_->GetString(x.str_id());
}

bool Table::AddString(const string& src,
                      table::StringType* dest,
                      double weight) {
  string_table_builder_->Add(src, weight, &dest->str_id());
  return true;
}

bool Table::OnBuildStart() {
  string_table_builder_.reset(new StringTableBuilder);
  return true;
}

bool Table::OnBuildFinish() {
  string_table_builder_->Build();
  // saving string table image
  size_t image_size = string_table_builder_->BinarySize();
  char* image = Allocate<char>(image_size);
  if (!image) {
    LOG(ERROR) << "Error creating string table image.";
    return false;
  }
  string_table_builder_->Dump(image, image_size);
  // Re-resolve metadata_ / syllabary_ / index_ in case Allocate triggered MappedFile::Resize
  // and remapped the underlying region at a new virtual address (e.g. Android 4KB pages).
  metadata_ = Find<table::Metadata>(0);
  if (!metadata_) {
    LOG(ERROR) << "Error relocating metadata after string table allocation.";
    return false;
  }
  syllabary_ = metadata_->syllabary.get();
  index_ = metadata_->index.get();
  metadata_->string_table = image;
  metadata_->string_table_size = image_size;
  return true;
}

bool Table::OnLoad() {
  string_table_.reset(new StringTable(metadata_->string_table.get(),
                                      metadata_->string_table_size));
  return true;
}

Table::Table(const path& file_path) : MappedFile(file_path) {}

Table::~Table() {}

bool Table::Load() {
  LOG(INFO) << "loading table file: " << file_path();

  if (IsOpen())
    Close();

  if (!OpenReadOnly()) {
    LOG(ERROR) << "Error opening table file '" << file_path() << "'.";
    return false;
  }

  metadata_ = Find<table::Metadata>(0);
  if (!metadata_) {
    LOG(ERROR) << "metadata not found.";
    Close();
    return false;
  }
  if (strncmp(metadata_->format, kTableFormatPrefix, kTableFormatPrefixLen)) {
    LOG(ERROR) << "invalid metadata.";
    Close();
    return false;
  }
  double format_version = atof(&metadata_->format[kTableFormatPrefixLen]);
  if (format_version < kTableFormatLowestCompatible - DBL_EPSILON) {
    LOG(ERROR) << "table format version " << format_version
               << " is no longer supported. please upgrade to version "
               << kTableFormatLatest;
    return false;
  }

  syllabary_ = metadata_->syllabary.get();
  if (!syllabary_) {
    LOG(ERROR) << "syllabary not found.";
    Close();
    return false;
  }
  index_ = metadata_->index.get();
  if (!index_) {
    LOG(ERROR) << "table index not found.";
    Close();
    return false;
  }

  return OnLoad();
}

bool Table::Save() {
  LOG(INFO) << "saving table file: " << file_path();

  if (!index_) {
    LOG(ERROR) << "the table has not been constructed!";
    return false;
  }

  return ShrinkToFit();
}

uint32_t Table::dict_file_checksum() const {
  return metadata_ ? metadata_->dict_file_checksum : 0;
}

bool Table::Build(const Syllabary& syllabary,
                  const Vocabulary& vocabulary,
                  size_t num_entries,
                  uint32_t dict_file_checksum) {
  const size_t kReservedSize = 16384;
  size_t num_syllables = syllabary.size();
  size_t estimated_file_size =
      kReservedSize + 64 * num_syllables + 96 * num_entries;
  LOG(INFO) << "building table.";
  LOG(INFO) << "num syllables: " << num_syllables;
  LOG(INFO) << "num entries: " << num_entries;
  LOG(INFO) << "estimated file size: " << estimated_file_size;
  if (!Create(estimated_file_size)) {
    LOG(ERROR) << "Error creating table file '" << file_path() << "'.";
    return false;
  }

  LOG(INFO) << "creating metadata.";
  metadata_ = Allocate<table::Metadata>();
  if (!metadata_) {
    LOG(ERROR) << "Error creating metadata in file '" << file_path() << "'.";
    return false;
  }
  metadata_->dict_file_checksum = dict_file_checksum;
  metadata_->num_syllables = num_syllables;
  metadata_->num_entries = num_entries;

  if (!OnBuildStart()) {
    return false;
  }

  LOG(INFO) << "creating syllabary.";
  syllabary_ = CreateArray<table::StringType>(num_syllables);
  if (!syllabary_) {
    LOG(ERROR) << "Error creating syllabary.";
    return false;
  } else {
    size_t i = 0;
    for (const string& syllable : syllabary) {
      AddString(syllable, &syllabary_->at[i++], 0.0);
    }
  }
  const size_t syllabary_offset =
      reinterpret_cast<char*>(syllabary_) - address();
  metadata_ = Find<table::Metadata>(0);
  if (!metadata_) {
    return false;
  }
  syllabary_ = reinterpret_cast<Array<table::StringType>*>(
      address() + syllabary_offset);
  metadata_->syllabary = syllabary_;

  LOG(INFO) << "creating table index.";
  index_ = BuildIndex(vocabulary, num_syllables);
  if (!index_) {
    LOG(ERROR) << "Error creating table index.";
    return false;
  }
  const size_t index_offset = reinterpret_cast<char*>(index_) - address();
  metadata_ = Find<table::Metadata>(0);
  if (!metadata_) {
    return false;
  }
  syllabary_ = metadata_->syllabary.get();
  index_ = reinterpret_cast<table::Index*>(address() + index_offset);
  metadata_->index = index_;

  if (!OnBuildFinish()) {
    return false;
  }

  metadata_ = Find<table::Metadata>(0);
  if (!metadata_) {
    return false;
  }
  syllabary_ = metadata_->syllabary.get();
  index_ = metadata_->index.get();

  // at last, complete the metadata
  std::strncpy(metadata_->format, kTableFormatLatest,
               table::Metadata::kFormatMaxLength);
  return true;
}

table::Index* Table::BuildIndex(const Vocabulary& vocabulary,
                                size_t num_syllables) {
  return reinterpret_cast<table::Index*>(
      BuildHeadIndex(vocabulary, num_syllables));
}

table::HeadIndex* Table::BuildHeadIndex(const Vocabulary& vocabulary,
                                        size_t num_syllables) {
  auto index = CreateArray<table::HeadIndexNode>(num_syllables);
  if (!index) {
    return NULL;
  }
  const size_t index_offset = reinterpret_cast<char*>(index) - address();
  for (const auto& v : vocabulary) {
    int syllable_id = v.first;
    index = reinterpret_cast<table::HeadIndex*>(address() + index_offset);
    const auto& entries(v.second.entries);
    if (!BuildEntryList(entries, &index->at[syllable_id].entries)) {
      return NULL;
    }
    if (v.second.next_level) {
      Code code;
      code.push_back(syllable_id);
      auto next_level_index = BuildTrunkIndex(code, *v.second.next_level);
      if (!next_level_index) {
        return NULL;
      }
      const size_t next_offset =
          reinterpret_cast<char*>(next_level_index) - address();
      index = reinterpret_cast<table::HeadIndex*>(address() + index_offset);
      index->at[syllable_id].next_level =
          reinterpret_cast<table::PhraseIndex*>(address() + next_offset);
    }
  }
  return reinterpret_cast<table::HeadIndex*>(address() + index_offset);
}

table::TrunkIndex* Table::BuildTrunkIndex(const Code& prefix,
                                          const Vocabulary& vocabulary) {
  auto index = CreateArray<table::TrunkIndexNode>(vocabulary.size());
  if (!index) {
    return NULL;
  }
  const size_t index_offset = reinterpret_cast<char*>(index) - address();
  size_t count = 0;
  for (const auto& v : vocabulary) {
    int syllable_id = v.first;
    const size_t node_idx = count++;
    index = reinterpret_cast<table::TrunkIndex*>(address() + index_offset);
    index->at[node_idx].key = syllable_id;
    const auto& entries(v.second.entries);
    if (!BuildEntryList(entries, &index->at[node_idx].entries)) {
      return NULL;
    }
    if (v.second.next_level) {
      Code code(prefix);
      code.push_back(syllable_id);
      if (code.size() < Code::kIndexCodeMaxLength) {
        auto next_level_index = BuildTrunkIndex(code, *v.second.next_level);
        if (!next_level_index) {
          return NULL;
        }
        const size_t next_offset =
            reinterpret_cast<char*>(next_level_index) - address();
        index = reinterpret_cast<table::TrunkIndex*>(address() + index_offset);
        index->at[node_idx].next_level =
            reinterpret_cast<table::PhraseIndex*>(address() + next_offset);
      } else {
        auto tail_index = BuildTailIndex(code, *v.second.next_level);
        if (!tail_index) {
          return NULL;
        }
        const size_t tail_offset =
            reinterpret_cast<char*>(tail_index) - address();
        index = reinterpret_cast<table::TrunkIndex*>(address() + index_offset);
        index->at[node_idx].next_level =
            reinterpret_cast<table::PhraseIndex*>(address() + tail_offset);
      }
    }
  }
  return reinterpret_cast<table::TrunkIndex*>(address() + index_offset);
}

table::TailIndex* Table::BuildTailIndex(const Code& prefix,
                                        const Vocabulary& vocabulary) {
  if (vocabulary.find(-1) == vocabulary.end()) {
    return NULL;
  }
  const auto& page(vocabulary.find(-1)->second);
  DLOG(INFO) << "page size: " << page.entries.size();
  auto index = CreateArray<table::LongEntry>(page.entries.size());
  if (!index) {
    return NULL;
  }
  const size_t index_offset = reinterpret_cast<char*>(index) - address();
  size_t count = 0;
  for (const auto& src : page.entries) {
    DLOG(INFO) << "count: " << count;
    DLOG(INFO) << "entry: " << src->text;
    const size_t entry_idx = count++;
    size_t extra_code_length = src->code.size() - Code::kIndexCodeMaxLength;
    DLOG(INFO) << "extra code length: " << extra_code_length;
    auto* extra_ptr = Allocate<SyllableId>(extra_code_length);
    if (!extra_ptr) {
      LOG(ERROR) << "Error creating code sequence; file size: " << file_size();
      return NULL;
    }
    const size_t extra_offset =
        reinterpret_cast<char*>(extra_ptr) - address();
    index = reinterpret_cast<table::TailIndex*>(address() + index_offset);
    auto& dest(index->at[entry_idx]);
    dest.extra_code.size = extra_code_length;
    dest.extra_code.at =
        reinterpret_cast<SyllableId*>(address() + extra_offset);
    std::copy(src->code.begin() + Code::kIndexCodeMaxLength, src->code.end(),
              dest.extra_code.begin());
    BuildEntry(*src, &dest.entry);
  }
  return reinterpret_cast<table::TailIndex*>(address() + index_offset);
}

Array<table::Entry>* Table::BuildEntryArray(const ShortDictEntryList& entries) {
  auto array = CreateArray<table::Entry>(entries.size());
  if (!array) {
    return NULL;
  }
  for (size_t i = 0; i < entries.size(); ++i) {
    if (!BuildEntry(*entries[i], &array->at[i])) {
      return NULL;
    }
  }
  return array;
}

bool Table::BuildEntryList(const ShortDictEntryList& src,
                           List<table::Entry>* dest) {
  if (!dest)
    return false;
  const size_t dest_offset = reinterpret_cast<char*>(dest) - address();
  auto* entries = Allocate<table::Entry>(src.size());
  if (!entries) {
    LOG(ERROR) << "Error creating table entries; file size: " << file_size();
    return false;
  }
  const size_t entries_offset = reinterpret_cast<char*>(entries) - address();
  dest = reinterpret_cast<List<table::Entry>*>(address() + dest_offset);
  entries = reinterpret_cast<table::Entry*>(address() + entries_offset);
  dest->size = src.size();
  dest->at = entries;
  size_t i = 0;
  for (auto d = src.begin(); d != src.end(); ++d, ++i) {
    if (!BuildEntry(**d, &entries[i]))
      return false;
  }
  return true;
}

bool Table::BuildEntry(const ShortDictEntry& dict_entry, table::Entry* entry) {
  if (!entry)
    return false;
  if (!AddString(dict_entry.text, &entry->text, dict_entry.weight)) {
    LOG(ERROR) << "Error creating table entry '" << dict_entry.text
               << "'; file size: " << file_size();
    return false;
  }
  entry->weight = static_cast<table::Weight>(dict_entry.weight);
  return true;
}

bool Table::GetSyllabary(Syllabary* result) {
  if (!result || !syllabary_)
    return false;
  for (size_t i = 0; i < syllabary_->size; ++i) {
    result->insert(GetSyllableById(static_cast<SyllableId>(i)));
  }
  return true;
}
string Table::GetSyllableById(SyllableId syllable_id) {
  if (!syllabary_ || syllable_id < 0 ||
      syllable_id >= static_cast<SyllableId>(syllabary_->size))
    return string();
  return GetString(syllabary_->at[syllable_id]);
}

TableAccessor Table::QueryWords(SyllableId syllable_id) {
  TableQuery query(index_);
  return query.Access(syllable_id);
}

TableAccessor Table::QueryPhrases(const Code& code) {
  if (code.empty())
    return TableAccessor();
  TableQuery query(index_);
  for (size_t i = 0; i < Code::kIndexCodeMaxLength; ++i) {
    if (code.size() == i + 1)
      return query.Access(code[i]);
    if (!query.Advance(code[i]))
      return TableAccessor();
  }
  return query.Access(-1);
}

// log(0.05) ≈ -3.0
const double kPenaltyForAmbiguousSyllable = -2.995732274;

namespace {

bool HasNormalSpellingAtPos(const SpellingIndex& spellings_map) {
  for (const auto& kv : spellings_map) {
    for (const auto* props : kv.second) {
      if (props && props->type == kNormalSpelling) {
        return true;
      }
    }
  }
  return false;
}

bool HasNormalHeadEntryAtPos(const SpellingIndex& spellings_map,
                             const table::HeadIndex* head_index,
                             SyllableId num_syllables) {
  if (!head_index)
    return false;
  for (const auto& kv : spellings_map) {
    const SyllableId syll_id = kv.first;
    if (syll_id < 0 || syll_id >= num_syllables)
      continue;
    if (head_index->at[syll_id].entries.size == 0)
      continue;
    for (const auto* props : kv.second) {
      if (props && props->type == kNormalSpelling) {
        return true;
      }
    }
  }
  return false;
}

struct FlatSpelling {
  SyllableId id;
  const SpellingPropertiesList* props;
};

void QueryTrunkDfs(const SyllableGraph& syll_graph,
                   const vector<vector<FlatSpelling>>& flat_at,
                   const vector<uint8_t>& normal_at,
                   const table::TrunkIndex* trunk,
                   size_t depth,
                   size_t current_pos,
                   double cred_sum,
                   double qlen_sum,
                   const Code& code_buf,
                   Code* mut_code,
                   TableQueryResult* result,
                   bool skip_interior_abbrev,
                   size_t max_abbrev_dfs_depth) {
  if (!trunk || trunk->size == 0 || current_pos >= flat_at.size())
    return;
  const auto& spellings_vec = flat_at[current_pos];
  if (spellings_vec.empty())
    return;
  const bool prune_abbrev_here =
      skip_interior_abbrev && (normal_at[current_pos] != 0);

  auto visit_match = [&](const table::TrunkIndexNode* node,
                         const SpellingPropertiesList& props_list) {
    if (node->entries.size == 0 && !node->next_level)
      return;
    (*mut_code)[depth] = node->key;
    for (const auto* props : props_list) {
      const size_t end_pos = props->end_pos;
      if (prune_abbrev_here && props->type >= kAbbreviation &&
          end_pos < syll_graph.interpreted_length) {
        continue;
      }
      const double next_cred = cred_sum + props->credibility;
      const double next_qlen =
          qlen_sum +
          (props->type == kNormalSpelling ? 1.0 : 0.0) * (end_pos - current_pos);
      if (node->entries.size > 0) {
        (*result)[end_pos].emplace_back(
            Code(code_buf.cbegin(), code_buf.cbegin() + depth + 1),
            &node->entries, next_cred, next_qlen);
      }
      if (max_abbrev_dfs_depth > 0 && next_qlen == 0.0 &&
          depth + 1 >= max_abbrev_dfs_depth) {
        continue;
      }
      if (node->next_level && end_pos < syll_graph.interpreted_length) {
        if (depth + 1 < Code::kIndexCodeMaxLength) {
          QueryTrunkDfs(syll_graph, flat_at, normal_at,
                        &node->next_level->trunk(), depth + 1, end_pos,
                        next_cred, next_qlen, code_buf, mut_code, result,
                        skip_interior_abbrev, max_abbrev_dfs_depth);
        } else {
          const auto* tail = &node->next_level->tail();
          if (tail->size > 0 && end_pos < flat_at.size() &&
              !flat_at[end_pos].empty()) {
            (*result)[end_pos].emplace_back(
                Code(code_buf.cbegin(),
                     code_buf.cbegin() + Code::kIndexCodeMaxLength),
                tail, next_cred, next_qlen);
          }
        }
      }
    }
  };

  const table::TrunkIndexNode* t_cur = trunk->begin();
  const table::TrunkIndexNode* const t_end = trunk->end();
  if (trunk->size <= spellings_vec.size() * 2) {
    size_t s_idx = 0;
    const size_t s_len = spellings_vec.size();
    while (t_cur != t_end && s_idx < s_len) {
      const SyllableId tk = t_cur->key;
      const SyllableId sk = spellings_vec[s_idx].id;
      if (tk < sk) {
        ++t_cur;
      } else if (sk < tk) {
        ++s_idx;
      } else {
        if (t_cur->entries.size > 0 || t_cur->next_level) {
          visit_match(t_cur, *spellings_vec[s_idx].props);
        }
        ++t_cur;
        ++s_idx;
      }
    }
  } else {
    for (const auto& sp : spellings_vec) {
      table::TrunkIndexNode target;
      target.key = sp.id;
      t_cur = std::lower_bound(t_cur, t_end, target, node_less);
      if (t_cur == t_end)
        break;
      if (t_cur->key == sp.id) {
        visit_match(t_cur, *sp.props);
        ++t_cur;
        if (t_cur == t_end)
          break;
      }
    }
  }
}

}  // namespace

bool Table::Query(const SyllableGraph& syll_graph,
                  size_t start_pos,
                  TableQueryResult* result,
                  bool skip_interior_abbrev,
                  size_t max_abbrev_dfs_depth) {
  if (!result || !index_ || start_pos >= syll_graph.interpreted_length)
    return false;
  result->clear();
  auto index = syll_graph.indices.find(start_pos);
  if (index == syll_graph.indices.end() || index->second.empty())
    return false;

  const size_t max_pos = syll_graph.interpreted_length;
  vector<vector<FlatSpelling>> flat_at(max_pos + 1);
  vector<uint8_t> normal_at(max_pos + 1, 0);
  for (auto it = index; it != syll_graph.indices.end(); ++it) {
    if (it->first > max_pos)
      break;
    auto& dst = flat_at[it->first];
    dst.reserve(it->second.size());
    bool has_norm = false;
    for (const auto& kv : it->second) {
      dst.push_back({kv.first, &kv.second});
      if (skip_interior_abbrev && !has_norm) {
        for (const auto* p : kv.second) {
          if (p && p->type == kNormalSpelling) {
            has_norm = true;
            break;
          }
        }
      }
    }
    if (has_norm)
      normal_at[it->first] = 1;
  }

  Code code_buf;
  code_buf.resize(Code::kIndexCodeMaxLength);
  const auto& const_buf = code_buf;
  const auto num_syllables = static_cast<SyllableId>(index_->size);
  const bool prune_abbrev_at_start =
      skip_interior_abbrev &&
      HasNormalHeadEntryAtPos(index->second, index_, num_syllables);
  for (const auto& sp : flat_at[start_pos]) {
    const SyllableId syll_id = sp.id;
    if (syll_id < 0 || syll_id >= num_syllables)
      continue;
    const auto& node = index_->at[syll_id];
    if (node.entries.size == 0 && !node.next_level)
      continue;
    code_buf[0] = syll_id;
    for (const auto* props : *sp.props) {
      const size_t end_pos = props->end_pos;
      if (prune_abbrev_at_start && props->type >= kAbbreviation &&
          end_pos < syll_graph.interpreted_length) {
        continue;
      }
      const double next_cred = props->credibility;
      const double next_qlen =
          (props->type == kNormalSpelling ? 1.0 : 0.0) * (end_pos - start_pos);
      if (node.entries.size > 0) {
        (*result)[end_pos].emplace_back(
            Code(const_buf.cbegin(), const_buf.cbegin() + 1), &node.entries,
            next_cred, next_qlen);
      }
      if (max_abbrev_dfs_depth > 0 && next_qlen == 0.0 &&
          max_abbrev_dfs_depth <= 1) {
        continue;
      }
      if (node.next_level && end_pos < syll_graph.interpreted_length) {
        QueryTrunkDfs(syll_graph, flat_at, normal_at,
                      &node.next_level->trunk(), 1, end_pos, next_cred,
                      next_qlen, const_buf, &code_buf, result,
                      skip_interior_abbrev, max_abbrev_dfs_depth);
      }
    }
  }
  return !result->empty();
}

string Table::GetEntryText(const table::Entry& entry) {
  return GetString(entry.text);
}

}  // namespace rime
