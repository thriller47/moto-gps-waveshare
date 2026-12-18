#include "mn07_wire.h"
#include <cassert>
#include <iomanip>
#include <iostream>
#include <random>
#include <sstream>
#include <string>
struct XY { int32_t x,y; };
using Ids=std::vector<uint64_t>;
using Points=std::vector<XY>;

static std::string hex(const std::vector<uint8_t>& v){
  std::ostringstream s;for(auto b:v)s<<std::hex<<std::setfill('0')<<std::setw(2)<<unsigned(b);return s.str();
}
static std::vector<uint8_t> as_bytes(const std::string& s){return {s.begin(),s.end()};}
static void emit(mn07::WireWriter& writer,std::ostringstream& text,uint64_t way,const Ids& ids,const Points& pts){
  writer.append(way,ids,pts);
  text<<way<<'\t';for(auto i:ids)text<<i<<',';
  for(auto p:pts)text<<'\t'<<p.x<<','<<p.y;
  text<<'\n';
}
int main(int argc,char**){
  {
    mn07::WireWriter w;
    assert(hex(std::move(w).finish())=="4d4e303700000000");
  }
  {
    mn07::WireWriter w;
    w.append(1,Ids{2,3},Points{{-1,2},{3,-4}});
    assert(hex(std::move(w).finish())=="4d4e3037010000000100000000000000020000000200000002000000000000000300000000000000ffffffff0200000003000000fcffffff");
  }
  {
    mn07::WireWriter w;
    try{w.append(0,Ids{},Points{{0,0},{1,1}});assert(false);}catch(const std::runtime_error&){}
    try{w.append(1,Ids{},Points{{0,0}});assert(false);}catch(const std::runtime_error&){}
    try{w.append(1,Ids(mn07::kMaxIds+1,1),Points{{0,0},{1,1}});assert(false);}catch(const std::runtime_error&){}
    try{w.append(1,Ids{},Points(mn07::kMaxPoints+1));assert(false);}catch(const std::runtime_error&){}
  }
  if(argc>1){
    std::mt19937_64 random(7);
    for(unsigned k=0;k<203;k++){
      mn07::WireWriter w;std::ostringstream s;
      if(k==1)emit(w,s,9223372036854775807ULL,{1,9223372036854775807ULL},{{-180000000,90000000},{180000000,-90000000}});
      if(k==2)emit(w,s,42,{0,UINT64_MAX,17},{{-5,-2},{5,2}});
      if(k>2)for(unsigned j=0;j<1+random()%8;j++){
        Points pts;Ids ids;
        unsigned n=2+random()%100;
        for(unsigned i=0;i<n;i++)pts.push_back({int32_t(random()%360000001)-180000000,int32_t(random()%180000001)-90000000});
        const unsigned id_count=(j%3==0)?n:random()%120;
        for(unsigned i=0;i<id_count;i++)ids.push_back(j%3==0?1+(random()>>1):random());
        emit(w,s,1+(random()>>1),ids,pts);
      }
      std::cout<<hex(std::move(w).finish())<<" "<<hex(as_bytes(s.str()))<<"\n";
    }
  } else std::cout<<"MN07 wire writer OK\n";
}
