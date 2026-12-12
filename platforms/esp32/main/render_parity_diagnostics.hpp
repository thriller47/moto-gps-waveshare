#pragma once

#include <optional>
#include "render_local_2d.hpp"
#include "moto_nav_presenter.hpp"
#include "moto_render_core.hpp"

namespace moto::offload {

// E-INT2c.1, diagnostic only. V1 local scenes omit their geographic
// origin. Test the current legacy MapScene's origin against ALL ordered
// road vertices/spans before interpreting a local coordinate as geographic.
// Quantization may alias nearby origins: this is evidence of compatibility,
// NOT proof of provenance or authorization for autonomous rendering.
struct LegacyMapBasis {
  std::uint32_t revision=0;
  ble::GeoPointE6 origin{};
};
enum class AlignedProbeStatus : std::int32_t {
  NoView=0, InvalidNavigation=1, MissingBasis=2, RoadLayoutMismatch=3,
  RoadPointsMismatch=4, PoseOutOfRange=5, Compared=6,
  LiveMatched=7, HandoffRejected=8
};
enum class RawRouteMatch : std::int32_t { Unknown=0, Counts=1, Points=2, Match=3 };
struct AlignedProbe {
  AlignedProbeStatus status=AlignedProbeStatus::InvalidNavigation;
  RawRouteMatch route=RawRouteMatch::Unknown;
  std::optional<ble::RenderCamera> camera;
};

inline std::optional<ble::RenderPoint> quantize_in_map_basis(
    ble::GeoPointE6 basis, const nav::Gcj02Point& p) noexcept {
  if (std::abs(static_cast<std::int64_t>(basis.latitude_e6))>85000000 ||
      std::abs(static_cast<std::int64_t>(basis.longitude_e6))>180000000 ||
      !std::isfinite(p.latitude_deg) || !std::isfinite(p.longitude_deg) ||
      std::abs(p.latitude_deg)>85.0 || std::abs(p.longitude_deg)>180.0)
    return std::nullopt;
  const double lat=basis.latitude_e6/1e6,lon=basis.longitude_e6/1e6;
  if (std::abs(p.longitude_deg-lon)>180.0) return std::nullopt;
  const double east=(p.longitude_deg-lon)*moto::render::kMetresPerDegree*
      std::cos(lat*moto::render::kPi/180.0)*8.0;
  const double south=(lat-p.latitude_deg)*moto::render::kMetresPerDegree*8.0;
  // Kotlin roundToInt ties toward +infinity, not away from zero.
  const double x=std::floor(east+0.5),y=std::floor(south+0.5);
  if (x<-32768 || x>32767 || y<-32768 || y>32767) return std::nullopt;
  return ble::RenderPoint{static_cast<std::int16_t>(x),static_cast<std::int16_t>(y)};
}
inline bool same_quantized(ble::GeoPointE6 basis,const nav::Gcj02Point& p,
                           ble::RenderPoint q,double east_scale) noexcept {
  // The legacy snapshot stores E6 points as doubles. Reconstruct the
  // integer coordinates before conversion to avoid half-unit FP tie noise.
  if (!std::isfinite(p.latitude_deg) || !std::isfinite(p.longitude_deg) ||
      std::abs(p.latitude_deg)>85.0 || std::abs(p.longitude_deg)>180.0) return false;
  const auto lat=std::lround(p.latitude_deg*1e6);
  const auto lon=std::lround(p.longitude_deg*1e6);
  if (std::abs(p.latitude_deg-lat/1e6)>1e-10 ||
      std::abs(p.longitude_deg-lon/1e6)>1e-10) return false;
  const double east=(lon-static_cast<double>(basis.longitude_e6))/1e6*
      east_scale*8.0;
  const double south=(static_cast<double>(basis.latitude_e6)-lat)/1e6*
      moto::render::kMetresPerDegree*8.0;
  // Accept numerical noise at a true quantization boundary only.
  return std::abs(east-q.x)<=0.50000001 && std::abs(south-q.y)<=0.50000001;
}

// Prepare a separate, never-published camera at the legacy display pose.
// Snapshot and basis must be from the same render-task copy. No guess if
// legacy map was replaced, has no roads, or its ordered points disagree.
// The normal full-frame comparator is then run unchanged.
inline AlignedProbe align_probe_to_legacy(const ble::RenderScene& scene,
    const ble::RenderCamera& received, const nav::NavSnapshot& snapshot,
    const LegacyMapBasis& basis, std::uint32_t token,std::uint32_t generation,
    double legacy_zoom,bool legacy_zoom_active) noexcept {
  AlignedProbe result;
  if (!(scene.identity==received.identity) || !token ||
      scene.identity.route_token!=token || scene.identity.route_generation!=generation ||
      snapshot.route_generation!=generation ||
      snapshot.state!=nav::NavState::Navigating || !snapshot.has_destination ||
      !snapshot.has_usable_fix || snapshot.gnss_stale || snapshot.off_route ||
      snapshot.route_request_in_flight || !snapshot.has_route_view ||
      snapshot.route_view_point_count<2 ||
      snapshot.route_view_point_count>nav::kRouteViewPointCapacity ||
      received.perspective_percent!=0 || !std::isfinite(legacy_zoom) ||
      legacy_zoom<1.0 || legacy_zoom>4.0 || !std::isfinite(snapshot.heading_deg))
    return result;
  result.status=AlignedProbeStatus::MissingBasis;
  if (!basis.revision || basis.revision!=snapshot.map_scene_revision ||
      !snapshot.has_road_context || !snapshot.road_context_point_count ||
      !snapshot.road_context_polyline_count ||
      std::abs(static_cast<std::int64_t>(basis.origin.latitude_e6))>85000000 ||
      std::abs(static_cast<std::int64_t>(basis.origin.longitude_e6))>180000000)
    return result;
  result.status=AlignedProbeStatus::RoadLayoutMismatch;
  if (scene.roads.size()!=snapshot.road_context_point_count ||
      scene.spans.size()!=snapshot.road_context_polyline_count ||
      scene.roads.size()>nav::kRoadContextPointCapacity ||
      scene.spans.size()>nav::kRoadContextPolylineCapacity) return result;
  for (std::size_t i=0;i<scene.spans.size();++i) {
    const auto& a=scene.spans[i];const auto& b=snapshot.road_context_polylines[i];
    if (a.first!=b.first_point_index || a.count!=b.point_count ||
        a.road_class!=static_cast<std::uint8_t>(b.road_class)) return result;
  }
  const double east_scale=moto::render::kMetresPerDegree*
      std::cos(basis.origin.latitude_e6/1e6*moto::render::kPi/180.0);
  result.status=AlignedProbeStatus::RoadPointsMismatch;
  for (std::size_t i=0;i<scene.roads.size();++i)
    if (!same_quantized(basis.origin,snapshot.road_context_points[i],scene.roads[i],east_scale))
      return result;
  result.route=RawRouteMatch::Match;
  if (scene.route.size()!=snapshot.route_view_point_count) result.route=RawRouteMatch::Counts;
  else for (std::size_t i=0;i<scene.route.size();++i)
    if (!same_quantized(basis.origin,snapshot.route_view_points[i],scene.route[i],east_scale)) {
      result.route=RawRouteMatch::Points;break;
    }
  result.status=AlignedProbeStatus::PoseOutOfRange;
  const auto center=quantize_in_map_basis(basis.origin,snapshot.route_view_origin);
  if (!center || center->x<scene.min_x || center->x>scene.max_x ||
      center->y<scene.min_y || center->y>scene.max_y) return result;
  auto aligned=received;
  aligned.center=*center;
  double heading=std::fmod(static_cast<double>(snapshot.heading_deg),360.0);
  if (heading<0) heading+=360.0;
  aligned.heading_cdeg=static_cast<std::uint16_t>(std::lround(heading*100.0)%36000);
  constexpr double ppm=0.44*MOTO_UI_CANVAS_WIDTH/360.0;
  aligned.scale_q12=static_cast<std::uint16_t>(std::lround(ppm*legacy_zoom*4096));
  aligned.anchor_x_q4=static_cast<std::uint16_t>(MOTO_UI_CANVAS_WIDTH*8);
  aligned.anchor_y_q4=static_cast<std::uint16_t>(std::lround(196.0*MOTO_UI_CANVAS_WIDTH/360.0*16));
  aligned.flags=legacy_zoom_active ? 3 : 1;
  result.camera=aligned;
  result.status=AlignedProbeStatus::Compared;
  return result;
}
} // namespace moto::offload
