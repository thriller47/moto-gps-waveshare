#pragma once
#include <cstddef>
#include <cstdint>
#include <limits>
#include <stdexcept>
#include <utility>
#include <vector>

// MN07 wire v1: little-endian, explicit widths (not a native struct ABI).
// Header "MN07" + u32 record count; record = u64 way, u32 IDs,
// u32 points, IDs as u64, then (i32 x, i32 y)*points.
// ID and point counts are intentionally independent: the delta decides
// which graph records must be suppressed before requiring aligned IDs.
namespace mn07 {
inline constexpr std::size_t kMaxRecords=50000;
inline constexpr std::size_t kMaxPoints=150000;
inline constexpr std::size_t kMaxIds=300000;
inline constexpr std::size_t kMaxBytes=8+16*kMaxRecords+8*kMaxIds+8*kMaxPoints;

class WireWriter {
 public:
  WireWriter() : bytes_{'M','N','0','7',0,0,0,0} {}
  template <class Ids, class Points>
  void append(uint64_t way,const Ids& ids,const Points& points) {
    if (!way || way>uint64_t(std::numeric_limits<int64_t>::max()) ||
        records_>=kMaxRecords || points.size()<2 ||
        points.size()>kMaxPoints-points_ || ids.size()>kMaxIds-ids_)
      throw std::runtime_error("MN07 binary record/result cap");
    put64(way);put32(static_cast<uint32_t>(ids.size()));
    put32(static_cast<uint32_t>(points.size()));
    for(auto id:ids)put64(static_cast<uint64_t>(id));
    for(auto p:points){put32(static_cast<uint32_t>(p.x));put32(static_cast<uint32_t>(p.y));}
    ++records_;points_+=points.size();ids_+=ids.size();
  }
  std::vector<uint8_t> finish() && {
    for(unsigned i=0;i<4;i++)bytes_[4+i]=static_cast<uint8_t>(records_>>(8*i));
    return std::move(bytes_);
  }
 private:
  void put32(uint32_t value){for(unsigned i=0;i<4;i++)bytes_.push_back(static_cast<uint8_t>(value>>(8*i)));}
  void put64(uint64_t value){for(unsigned i=0;i<8;i++)bytes_.push_back(static_cast<uint8_t>(value>>(8*i)));}
  std::vector<uint8_t> bytes_;
  std::size_t records_=0,points_=0,ids_=0;
};
}
