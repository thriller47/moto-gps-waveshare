// Debug-only, independent Valhalla 3.9.3 graph reader.
// No use of the routing actor, no network, no modification of graph tiles.
#include <jni.h>
#include "mn07_wire.h"
#include <valhalla/baldr/graphreader.h>
#include <boost/property_tree/ptree.hpp>
#include <algorithm>
#include <cmath>
#include <cstdint>
#include <memory>
#include <unordered_set>
#include <sstream>
#include <stdexcept>
#include <string>
#include <vector>
using namespace valhalla::baldr;
using U=uint64_t;
struct Box { int w,s,e,n; };
struct XY { int x,y; };
static bool hit(XY a, XY b, Box q) {
  double lo=0,hi=1;
  double p[]={double(a.x)-b.x,double(b.x)-a.x,double(a.y)-b.y,double(b.y)-a.y};
  double v[]={double(a.x)-q.w,double(q.e)-a.x,double(a.y)-q.s,double(q.n)-a.y};
  for(int i=0;i<4;i++){if(p[i]==0){if(v[i]<0)return false;}else{
    double t=v[i]/p[i]; if(p[i]<0)lo=std::max(lo,t);else hi=std::min(hi,t);
    if(lo>hi)return false;
  }}return true;
}
static boost::property_tree::ptree config(const std::string& path){
  boost::property_tree::ptree c;c.put("tile_extract",path);c.put("tile_dir","");
  c.put("tile_url","");c.put("max_cache_size",U(32)*1024*1024);c.put("use_simple_mem_cache",true);c.put("global_synchronized_cache",false);
  return c;
}
template <class Emit>
static void visit(GraphReader& reader, Box q, Emit&& emit){
  if(q.w>=q.e||q.s>=q.n||q.w<=-180000000||q.e>=180000000||q.s<=-90000000||q.n>=90000000||
     int64_t(q.e)-q.w>250000||int64_t(q.n)-q.s>250000)
    throw std::runtime_error("MN06 invalid/window too large");
  // MN08c: bound scratch space without rejecting valid duplicate-heavy bins.
  constexpr size_t max_unique=150000;
  std::vector<U> ids;
  auto compact=[&] {
    std::sort(ids.begin(),ids.end(),[](U a,U b) {
      const U ta=GraphId(a).tile_base().value, tb=GraphId(b).tile_base().value;
      return ta!=tb ? ta<tb : a<b;
    });
    ids.erase(std::unique(ids.begin(),ids.end()),ids.end());
    if(ids.size()>max_unique)throw std::runtime_error("MN06 bin reference cap");
  };
  for(unsigned l=0;l<3;l++){
    double d=l==0?4:l==1?1:.25, bin=d/5;
    int cols=int(360/d);
    int x0=int(std::floor((q.w/1e6+180)/bin)),x1=int(std::floor((q.e/1e6+180)/bin));
    int y0=int(std::floor((q.s/1e6+90)/bin)),y1=int(std::floor((q.n/1e6+90)/bin));
    // Include neighboring bins for rounding at exact boundaries, still bounded.
    int maxx=cols*5-1,maxy=int(180/d)*5-1;
    for(int y=std::max(0,y0-1);y<=std::min(maxy,y1+1);y++)
      for(int x=std::max(0,x0-1);x<=std::min(maxx,x1+1);x++){
        GraphId id((y/5)*cols+x/5,l,0);auto tile=reader.GetGraphTile(id);
        if(!tile)continue;
        for(auto e:tile->GetBin((y%5)*5+x%5)){
          ids.push_back(e.value);
          if(ids.size()==2*max_unique)compact();
        }
      }
  }
  compact();
  size_t points=0,records=0;
  std::vector<XY> xy;
  std::unordered_set<U> seen_offsets;
  // Offsets are local to one tile. Preserve ascending raw ID within a tile.
  for(size_t pos=0;pos<ids.size();){
    const GraphId base=GraphId(ids[pos]).tile_base();
    auto tile=reader.GetGraphTile(base);
    if(!tile)throw std::runtime_error("MN06 missing edge reference");
    seen_offsets.clear();
    while(pos<ids.size() && GraphId(ids[pos]).tile_base().value==base.value){
      GraphId id(ids[pos++]);
      if(id.id()>=tile->header()->directededgecount())throw std::runtime_error("MN06 missing edge reference");
      auto e=tile->directededge(id);
      if(e->is_shortcut()||e->bss_connection()||unsigned(e->use())>12)continue;
      if(!seen_offsets.insert(e->edgeinfo_offset()).second)continue;
      auto info=tile->edgeinfo(e);auto way=info.wayid();if(!way)continue;
      const auto& s=info.shape();
      xy.clear();xy.reserve(s.size());
      for(const auto& p:s){
        if(!std::isfinite(p.lng())||!std::isfinite(p.lat())||std::abs(p.lng())>180||std::abs(p.lat())>90)
          throw std::runtime_error("MN06 invalid graph coordinate");
        xy.push_back({int(std::lround(p.lng()*1e6)),int(std::lround(p.lat()*1e6))});
      }
      bool intersects=false;for(size_t i=1;i<xy.size();i++)if(hit(xy[i-1],xy[i],q)){intersects=true;break;}
      if(!intersects)continue;
      points+=xy.size();if(points>150000||++records>50000)throw std::runtime_error("MN06 decoded result cap");
      emit(way,info.osm_node_ids(),xy);
    }
  }
  if(reader.OverCommitted())reader.Clear();
}
static std::string query(GraphReader& reader, Box q){
  std::ostringstream out;
  visit(reader,q,[&](U way,const auto& node_ids,const auto& xy){
    out<<way<<'\t';for(auto n:node_ids)out<<n<<',';
    for(auto p:xy)out<<'\t'<<p.x<<','<<p.y;
    out<<'\n';
  });
  return out.str();
}
static std::vector<uint8_t> query_binary(GraphReader& reader, Box q){
  mn07::WireWriter out;
  visit(reader,q,[&](U way,const auto& node_ids,const auto& xy){out.append(way,node_ids,xy);});
  return std::move(out).finish();
}
static void fail(JNIEnv* env,const char* msg){auto cls=env->FindClass("java/lang/IllegalStateException");if(cls)env->ThrowNew(cls,msg);}
extern "C" JNIEXPORT jlong JNICALL Java_com_motogps_android_map_next_Mn06Native_openReader(JNIEnv* env,jobject,jstring path){
  if(!path){fail(env,"Null TAR path");return 0;}
  const char* s=env->GetStringUTFChars(path,nullptr);if(!s)return 0;
  std::string p;
  try{p=s;}catch(...){env->ReleaseStringUTFChars(path,s);fail(env,"Path allocation error");return 0;}
  env->ReleaseStringUTFChars(path,s);
  try{return reinterpret_cast<jlong>(new GraphReader(config(p)));}
  catch(const std::exception& e){fail(env,e.what());return 0;}catch(...){fail(env,"MN06 open failed");return 0;}
}
extern "C" JNIEXPORT jstring JNICALL Java_com_motogps_android_map_next_Mn06Native_readWindow(JNIEnv* env,jobject,jlong handle,jint w,jint s,jint e,jint n){
  try{if(!handle)throw std::runtime_error("Closed reader");
      auto result=query(*reinterpret_cast<GraphReader*>(handle),{w,s,e,n});
      return env->NewStringUTF(result.c_str());
  }catch(const std::exception& ex){fail(env,ex.what());return nullptr;}catch(...){fail(env,"MN06 query failed");return nullptr;}
}
extern "C" JNIEXPORT jbyteArray JNICALL Java_com_motogps_android_map_next_Mn06Native_readWindowBinary(JNIEnv* env,jobject,jlong handle,jint w,jint s,jint e,jint n){
  try{if(!handle)throw std::runtime_error("Closed reader");
      auto result=query_binary(*reinterpret_cast<GraphReader*>(handle),{w,s,e,n});
      if(result.size()>mn07::kMaxBytes)throw std::runtime_error("MN07 binary size cap");
      const auto length=static_cast<jsize>(result.size());
      auto array=env->NewByteArray(length);
      if(!array)return nullptr;
      env->SetByteArrayRegion(array,0,length,reinterpret_cast<const jbyte*>(result.data()));
      return env->ExceptionCheck()?nullptr:array;
  }catch(const std::exception& ex){fail(env,ex.what());return nullptr;}catch(...){fail(env,"MN07 binary query failed");return nullptr;}
}
extern "C" JNIEXPORT void JNICALL Java_com_motogps_android_map_next_Mn06Native_closeReader(JNIEnv*,jobject,jlong handle){
  delete reinterpret_cast<GraphReader*>(handle);
}
