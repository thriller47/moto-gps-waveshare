#include "moto_nav_presenter.hpp"
#ifdef __EMSCRIPTEN__
#include "moto_map_perspective.hpp"
#endif

#include <algorithm>
#include <cctype>
#include <cmath>
#include <cstdint>
#include <limits>

namespace moto::nav {
namespace {

constexpr double kEarthRadiusM = 6'371'000.0;
constexpr double kPi = 3.14159265358979323846;
constexpr double kLegacyCanvasSize = 360.0;
constexpr double kUiScale =
    static_cast<double>(MOTO_UI_CANVAS_WIDTH) / kLegacyCanvasSize;
constexpr double kVehicleX = MOTO_UI_CANVAS_WIDTH / 2.0;
constexpr double kVehicleY = 196.0 * kUiScale;
// Normal map scale: route and surrounding MotoMap roads share
// exactly the same transform. The green route can zoom even when no MotoMap
// or Overpass scene is available. Zoom is continuous, not a level switch.
constexpr double kMapPixelsPerMeter = 0.44 * kUiScale;
constexpr double kManeuverZoomStartM = 100.0;
constexpr double kMaximumManeuverZoom = 4.0;

// The maneuver zoom must never depend on optional road-context availability.
// The old dependency originated from a fallback to turn arrows, now removed.
bool maneuver_zoom_available(const NavSnapshot& snapshot) {
  if (snapshot.state != NavState::Navigating ||
      !snapshot.has_next_maneuver ||
      !snapshot.has_route_view || snapshot.route_view_point_count < 2 ||
      !std::isfinite(snapshot.distance_to_next_maneuver_m) ||
      snapshot.distance_to_next_maneuver_m < 0.0 ||
      snapshot.distance_to_next_maneuver_m > kManeuverZoomStartM) {
    return false;
  }
  // Valhalla retains roundabouts through their exit vertex. Arrivals,
  // straight instructions and unknown types must never trigger a map zoom.
  switch (snapshot.next_maneuver.type) {
    case ManeuverType::Unknown:
    case ManeuverType::Continue:
    case ManeuverType::Arrive:
      return false;
    default:
      return true;
  }
}

double maneuver_zoom_factor(const NavSnapshot& snapshot) {
  if (!maneuver_zoom_available(snapshot)) return 1.0;
  const double fraction = std::clamp(
      (kManeuverZoomStartM - snapshot.distance_to_next_maneuver_m) /
          kManeuverZoomStartM,
      0.0, 1.0);
  // Original 1..4x maneuver zoom, unchanged. Geometry can only increase
  // magnification when the explicit simulator experiment is enabled.
  return 1.0 + (kMaximumManeuverZoom - 1.0) * fraction;
}


struct LocalBendZoom {
  double factor = 1.0;
  bool enough_geometry = false;
};

// Six fixed 36-m chords across the next 24..104 m. This also works when
// Valhalla's next maneuver refers to a DIFFERENT junction hundreds of metres
// ahead. Small per-vertex zigzags do not trigger zoom.
LocalBendZoom local_bend_zoom(const NavSnapshot& s) {
  if (!s.has_route_view || s.route_view_point_count < 4 ||
      s.route_view_point_count > kRouteViewPointCapacity ||
      !std::isfinite(s.route_view_origin.latitude_deg) ||
      !std::isfinite(s.route_view_origin.longitude_deg) ||
      std::abs(s.route_view_origin.latitude_deg) > 85.0)
    return {};
  struct XY { double x, y; };
  std::array<XY, kRouteViewPointCapacity> xy{};
  std::array<double, kRouteViewPointCapacity> along{};
  const double lat=s.route_view_origin.latitude_deg;
  const double lon=s.route_view_origin.longitude_deg;
  const double lon_scale=111195.0*std::cos(lat*kPi/180.0);
  const std::size_t count=s.route_view_point_count;
  for(std::size_t i=0;i<count;++i){
    const auto& p=s.route_view_points[i];
    if(!std::isfinite(p.latitude_deg)||!std::isfinite(p.longitude_deg))
      return {};
    xy[i]={(p.longitude_deg-lon)*lon_scale,(p.latitude_deg-lat)*111195.0};
    if(i)along[i]=along[i-1]+std::hypot(xy[i].x-xy[i-1].x,
                                        xy[i].y-xy[i-1].y);
  }
  if(along[count-1]<150.0)return {};
  LocalBendZoom result{1.0,true};
  double nearest=1e30, rider_s=0.0;
  // Only match the first 60 m of the GPS-forward BLE window; the opposite
  // leg of a small roundabout can be nearer but is not yet the rider's leg.
  for(std::size_t i=0;i+1<count&&along[i]<=60.0;++i){
    const double dx=xy[i+1].x-xy[i].x,dy=xy[i+1].y-xy[i].y;
    const double len2=dx*dx+dy*dy;
    if(len2<0.01)continue;
    const double len=std::sqrt(len2);
    const double cap=std::clamp((60.0-along[i])/len,0.0,1.0);
    const double t=std::clamp(-(xy[i].x*dx+xy[i].y*dy)/len2,0.0,cap);
    const double gap=std::hypot(xy[i].x+t*dx,xy[i].y+t*dy);
    if(gap<nearest){nearest=gap;rider_s=along[i]+t*len;}
  }
  if(nearest>35.0)return result; // Off-route: do not zoom on stale metadata.
  const auto point_at=[&](double s_m)->XY{
    const double d=std::clamp(s_m,0.0,along[count-1]);
    for(std::size_t i=0;i+1<count;++i){
      if(d<=along[i+1]||i+2==count){
        const double len=along[i+1]-along[i];
        const double t=len<0.001?0.0:(d-along[i])/len;
        return {xy[i].x+t*(xy[i+1].x-xy[i].x),
                xy[i].y+t*(xy[i+1].y-xy[i].y)};
      }
    }
    return xy[count-1];
  };
  for(int ahead=24;ahead<=104;ahead+=16){
    const double center=rider_s+ahead;
    if(center+18.0>along[count-1])continue;
    const XY a=point_at(center-18.0),b=point_at(center),
             c=point_at(center+18.0);
    const double ax=b.x-a.x,ay=b.y-a.y,bx=c.x-b.x,by=c.y-b.y;
    if(std::hypot(ax,ay)<10.0||std::hypot(bx,by)<10.0)continue;
    const double angle=std::abs(std::atan2(
        ax*by-ay*bx,ax*bx+ay*by))*180.0/kPi;
    if(angle<30.0)continue;
    const double severity=std::clamp((angle-30.0)/45.0,0.0,1.0);
    const double proximity=std::clamp((125.0-ahead)/100.0,0.0,1.0);
    result.factor=std::max(result.factor,1.0+3.0*severity*proximity);
  }
  return result;
}

// A curved 466 px street label must contain an actual road name. Valhalla
// instructions are kept in the navigation snapshot, but must not be rendered
// as a tiny, unreadable sentence around the bezel. Do not truncate UTF-8.
bool readable_street_name(const std::string& name) {
  if (name.empty() || name.size() > 56) return false;

  std::size_t glyph_count = 0;
  std::size_t spaces = 0;
  for (const unsigned char c : name) {
    if (c == '\n' || c == '\r' || c == '\t') return false;
    if ((c & 0xC0U) != 0x80U) ++glyph_count;
    if (c == ' ') ++spaces;
  }
  if (glyph_count > 32 || spaces > 6) return false;

  std::string lower = name;
  std::transform(lower.begin(), lower.end(), lower.begin(),
                 [](unsigned char c) {
                   return static_cast<char>(std::tolower(c));
                 });
  const char* const instruction_prefixes[] = {
      "svolta ", "svoltare ", "gira ", "prosegui ", "procedi ",
      "continua ", "mantieni ", "prendi ", "imbocca ", "entra ",
      "esci ", "segui ", "alla rotonda ", "turn ", "continue ",
      "take ", "keep ", "enter ", "exit "};
  for (const char* prefix : instruction_prefixes) {
    if (lower.rfind(prefix, 0) == 0) return false;
  }
  return true;
}

double radians(double degrees) { return degrees * kPi / 180.0; }

moto_ui_mode_t map_mode(const NavSnapshot& snapshot) {
  switch (snapshot.state) {
    case NavState::Idle:
    case NavState::Acquiring:
    case NavState::Planning:
      return MOTO_UI_ACQUIRING_FIX;
    case NavState::Navigating:
      return snapshot.network == NetworkState::Offline
                 ? MOTO_UI_OFFLINE
                 : MOTO_UI_NAVIGATING;
    case NavState::Rerouting:
      return MOTO_UI_REROUTING;
    case NavState::Arrived:
      return MOTO_UI_ARRIVED;
  }
  return MOTO_UI_ACQUIRING_FIX;
}

moto_ui_page_t map_page(DisplayPage page) {
  switch(page) {
    case DisplayPage::Navigation: return MOTO_UI_PAGE_NAVIGATION;
    case DisplayPage::Speed: return MOTO_UI_PAGE_SPEED;
    case DisplayPage::Compass: return MOTO_UI_PAGE_COMPASS;
    case DisplayPage::Music: return MOTO_UI_PAGE_MUSIC;
  }
  return MOTO_UI_PAGE_NAVIGATION;
}

moto_maneuver_t map_maneuver(ManeuverType maneuver, std::uint8_t roundabout_exit) {
  switch (maneuver) {
    case ManeuverType::SlightLeft:
      return MOTO_MANEUVER_SLIGHT_LEFT;
    case ManeuverType::Left:
    case ManeuverType::SharpLeft:
      return MOTO_MANEUVER_LEFT;
    case ManeuverType::SlightRight:
      return MOTO_MANEUVER_SLIGHT_RIGHT;
    case ManeuverType::Right:
    case ManeuverType::SharpRight:
    case ManeuverType::Exit:
      return MOTO_MANEUVER_RIGHT;
    case ManeuverType::UTurnLeft:
    case ManeuverType::UTurnRight:
      return MOTO_MANEUVER_UTURN;
    case ManeuverType::Roundabout:
      // Italian traffic circulates counter-clockwise. Show the exit direction,
      // not a fixed clockwise circle regardless of which exit is requested.
      switch (roundabout_exit) {
        case 1: return MOTO_MANEUVER_RIGHT;
        case 2: return MOTO_MANEUVER_STRAIGHT;
        case 3: return MOTO_MANEUVER_LEFT;
        case 4: return MOTO_MANEUVER_UTURN;
        default: return MOTO_MANEUVER_ROUNDABOUT;
      }
    case ManeuverType::Arrive:
      return MOTO_MANEUVER_ARRIVE;
    case ManeuverType::Unknown:
    case ManeuverType::Continue:
      return MOTO_MANEUVER_STRAIGHT;
  }
  return MOTO_MANEUVER_STRAIGHT;
}

moto_traffic_t map_traffic(TrafficLevel traffic) {
  switch (traffic) {
    case TrafficLevel::FreeFlow:
      return MOTO_TRAFFIC_CLEAR;
    case TrafficLevel::Slow:
      return MOTO_TRAFFIC_SLOW;
    case TrafficLevel::Congested:
      return MOTO_TRAFFIC_CONGESTED;
    case TrafficLevel::Severe:
      return MOTO_TRAFFIC_SEVERE;
    case TrafficLevel::Unknown:
      return MOTO_TRAFFIC_UNKNOWN;
  }
  return MOTO_TRAFFIC_UNKNOWN;
}

template <typename Integer>
Integer rounded_saturated(double value) {
  static_assert(std::numeric_limits<Integer>::is_integer,
                "destination must be an integer");
  if (!std::isfinite(value) || value <= 0.0) {
    return 0;
  }
  const double maximum =
      static_cast<double>(std::numeric_limits<Integer>::max());
  if (value >= maximum) {
    return std::numeric_limits<Integer>::max();
  }
  return static_cast<Integer>(std::floor(value + 0.5));
}

std::uint8_t progress_percent(const NavSnapshot& snapshot) {
  if (snapshot.state == NavState::Arrived) {
    return 100;
  }
  if (!std::isfinite(snapshot.total_distance_m) ||
      snapshot.total_distance_m <= 0.0 ||
      !std::isfinite(snapshot.route_progress_m)) {
    return 0;
  }
  const double percent = std::clamp(
      snapshot.route_progress_m / snapshot.total_distance_m * 100.0,
      0.0, 100.0);
  return rounded_saturated<std::uint8_t>(percent);
}

std::uint16_t normalized_heading(float value) {
  if (!std::isfinite(value)) {
    return 0;
  }
  double normalized = std::fmod(static_cast<double>(value), 360.0);
  if (normalized < 0.0) {
    normalized += 360.0;
  }
  return static_cast<std::uint16_t>(std::lround(normalized)) % 360;
}

std::uint32_t route_identity(const std::string& route_id) {
  if (route_id.empty()) return 0;
  std::uint32_t hash = 2'166'136'261U;
  for (const unsigned char byte : route_id) {
    hash ^= byte;
    hash *= 16'777'619U;
  }
  // Zero is reserved for the no-route state.
  return hash == 0 ? 1 : hash;
}

// Camera-independent fingerprint of a route view. The geometry moves through
// the 550m window while Valhalla's route identity stays the same.
std::uint32_t route_geometry_signature(const NavSnapshot& snapshot) {
  if (!snapshot.has_route_view || snapshot.route_view_point_count < 2) return 0;
  std::uint32_t hash = 2'166'136'261U;
  const auto mix = [&hash](std::uint32_t component) {
    for (int byte = 0; byte < 4; ++byte) {
      hash ^= (component >> (byte * 8)) & 0xFFU;
      hash *= 16'777'619U;
    }
  };
  mix(snapshot.route_view_point_count);
  for (std::size_t i = 0; i < snapshot.route_view_point_count; ++i) {
    const auto& p = snapshot.route_view_points[i];
    mix(static_cast<std::uint32_t>(std::lround(p.latitude_deg * 1'000'000.0)));
    mix(static_cast<std::uint32_t>(std::lround(p.longitude_deg * 1'000'000.0)));
  }
  return hash == 0 ? 1U : hash;
}

struct MapTransform {
  double origin_latitude_deg = 0.0;
  double origin_longitude_deg = 0.0;
  double longitude_pixels_per_degree = 1.0;
  double latitude_pixels_per_degree = 1.0;
  float sin_heading = 0.0F;
  float cos_heading = 1.0F;
#ifdef __EMSCRIPTEN__
  unsigned perspective_percent = 0;
#endif
};

MapTransform map_transform(const NavSnapshot& snapshot, double zoom_factor) {
  const double finite_heading =
      std::isfinite(snapshot.heading_deg) ? snapshot.heading_deg : 0.0;
  const double heading = radians(finite_heading);
  const double latitude_pixels_per_degree =
      (kPi / 180.0 * kEarthRadiusM * kMapPixelsPerMeter * zoom_factor);
  return {
      snapshot.route_view_origin.latitude_deg,
      snapshot.route_view_origin.longitude_deg,
      std::cos(radians(snapshot.route_view_origin.latitude_deg)) *
          latitude_pixels_per_degree,
      latitude_pixels_per_degree,
      static_cast<float>(std::sin(heading)),
      static_cast<float>(std::cos(heading)),
  };
}

struct ProjectedMapPoint {
  float x;
  float y;
};

ProjectedMapPoint project_map_point_precise(const Gcj02Point& point,
                                           const MapTransform& transform) {
  // Subtract geographic doubles before converting to screen-space floats.
  // Casting lat/lon first would lose metres of precision; after subtraction,
  // float is precise well below one pixel and avoids software-double rotation
  // for hundreds of points on the ESP32-S3's single-precision FPU.
  const float east = static_cast<float>(
      (point.longitude_deg - transform.origin_longitude_deg) *
      transform.longitude_pixels_per_degree);
  const float north = static_cast<float>(
      (point.latitude_deg - transform.origin_latitude_deg) *
      transform.latitude_pixels_per_degree);

  // Heading-up transform: the rider remains fixed and every real street
  // translates/rotates together under it, as on an automotive minimap.
  const float right = east * transform.cos_heading -
                       north * transform.sin_heading;
  const float forward = east * transform.sin_heading +
                         north * transform.cos_heading;
#ifdef __EMSCRIPTEN__
  if (transform.perspective_percent != 0) {
    const auto p = moto::ui::perspective::project(
        right, forward, transform.perspective_percent);
    return {p.x, p.y};
  }
#endif
  const float x = static_cast<float>(kVehicleX) + right;
  const float y = static_cast<float>(kVehicleY) - forward;
  return {std::clamp(x, -2'000.0F, 2'000.0F),
          std::clamp(y, -2'000.0F, 2'000.0F)};
}

moto_ui_point_t round_projected_map_point(const ProjectedMapPoint& p) {
  return {static_cast<std::int16_t>(std::lround(p.x)),
          static_cast<std::int16_t>(std::lround(p.y))};
}

void project_route_view(const NavSnapshot& snapshot,
                        const MapTransform& transform,
                        moto_ui_state_t& output) {
  output.route_point_count = 0;
  if (!snapshot.has_route_view || snapshot.route_view_point_count < 2) {
    return;
  }

  const std::size_t count = std::min<std::size_t>(
      snapshot.route_view_point_count, MOTO_UI_ROUTE_POINT_CAPACITY);
  for (std::size_t i = 0; i < count; ++i) {
    const auto p = project_map_point_precise(snapshot.route_view_points[i],
                                              transform);
    output.route_points[i] = round_projected_map_point(p);
#if defined(__EMSCRIPTEN__) || defined(MOTO_ESP_SUBPIXEL_EXPERIMENT)
    output.web_route_points[i] = {p.x, p.y};
#endif
  }
  output.route_point_count = static_cast<std::uint8_t>(count);
}

void project_waypoint_markers(const NavSnapshot& snapshot,
                              const MapTransform& transform,
                              moto_ui_state_t& output) {
  output.waypoint_marker_count = 0;
  if (!snapshot.has_route_view || snapshot.route_view_point_count < 2) return;
  const std::size_t count = std::min<std::size_t>(
      snapshot.waypoint_marker_count, MOTO_UI_WAYPOINT_MARKER_CAPACITY);
  for (std::size_t i = 0; i < count; ++i) {
    const auto p = project_map_point_precise(snapshot.waypoint_markers[i], transform);
    const auto number = snapshot.waypoint_marker_indices[i];
    // Zero is the final destination, numbered stops are 1..8.
    if (!std::isfinite(p.x) || !std::isfinite(p.y) ||
        number >= MOTO_UI_WAYPOINT_MARKER_CAPACITY) continue;
    const auto slot = output.waypoint_marker_count++;
    output.waypoint_markers[slot] = round_projected_map_point(p);
    output.waypoint_marker_indices[slot] = number;
  }
}

void project_speed_alert(const NavSnapshot& snapshot,
                         const MapTransform& transform,
                         moto_ui_state_t& output) {
  output.has_speed_alert = 0;
  output.has_speed_alert_marker = 0;
  if (!snapshot.has_speed_alert || snapshot.state != NavState::Navigating ||
      !snapshot.has_usable_fix || snapshot.gnss_stale || snapshot.off_route ||
      snapshot.route_request_in_flight || output.route_point_count < 2) return;
  output.has_speed_alert = 1;
  output.speed_alert_distance_m = snapshot.speed_alert_distance_m;
  const auto p = project_map_point_precise(snapshot.speed_alert_point,transform);
  if (!std::isfinite(p.x) || !std::isfinite(p.y)) return;
  float best = 6.0F;
  for (std::size_t i = 1; i < output.route_point_count; ++i) {
    const auto a = output.route_points[i-1];
    const auto b = output.route_points[i];
    const float dx = static_cast<float>(b.x-a.x);
    const float dy = static_cast<float>(b.y-a.y);
    const float sq = dx*dx+dy*dy;
    if (sq < 1.0F) continue;
    const float t = std::clamp(((p.x-a.x)*dx+(p.y-a.y)*dy)/sq,0.0F,1.0F);
    const float x = a.x+t*dx, y = a.y+t*dy;
    const float d = std::hypot(p.x-x,p.y-y);
    if (d <= best) {
      best = d;
      output.speed_alert_marker = round_projected_map_point({x,y});
      output.has_speed_alert_marker = 1;
    }
  }
}

void project_road_context(const NavSnapshot& snapshot,
                          const MapTransform& transform,
                          moto_ui_state_t& output) {
  output.road_point_count = 0;
  output.road_polyline_count = 0;
  if (!snapshot.has_road_context ||
      snapshot.road_context_point_count < 2 ||
      snapshot.road_context_polyline_count == 0) {
    return;
  }

  const std::size_t point_count = std::min<std::size_t>(
      snapshot.road_context_point_count, MOTO_UI_ROAD_POINT_CAPACITY);
  const std::size_t polyline_count = std::min<std::size_t>(
      snapshot.road_context_polyline_count,
      MOTO_UI_ROAD_POLYLINE_CAPACITY);
  for (std::size_t index = 0; index < point_count; ++index) {
    const auto p = project_map_point_precise(snapshot.road_context_points[index],
                                              transform);
    output.road_points[index] = round_projected_map_point(p);
#if defined(__EMSCRIPTEN__) || defined(MOTO_ESP_SUBPIXEL_EXPERIMENT)
    output.web_road_points[index] = {p.x, p.y};
#endif
  }

  std::size_t accepted_polylines = 0;
  for (std::size_t index = 0; index < polyline_count; ++index) {
    const RoadContextPolylineSpan& span =
        snapshot.road_context_polylines[index];
    const std::size_t first = span.first_point_index;
    const std::size_t count = span.point_count;
    if (count < 2 || first >= point_count || count > point_count - first) {
      continue;
    }
    output.road_polylines[accepted_polylines] = {
        static_cast<std::uint8_t>(first),
        static_cast<std::uint8_t>(count),
        static_cast<std::uint8_t>(span.road_class),
    };
    ++accepted_polylines;
  }
  output.road_point_count = static_cast<std::uint8_t>(point_count);
  output.road_polyline_count =
      static_cast<std::uint8_t>(accepted_polylines);
}

}  // namespace

NavPresenter::NavPresenter() { update(NavSnapshot{}); }

void NavPresenter::set_experimental_curve_zoom_enabled(bool enabled) noexcept {
  if (experimental_curve_zoom_enabled_ == enabled) return;
  experimental_curve_zoom_enabled_ = enabled;
  curve_zoom_held_ = 1.0;
  curve_distance_since_detection_m_ = 0.0;
  curve_prev_fix_ = false;
}

double NavPresenter::applied_zoom_factor() const noexcept {
  return applied_zoom_factor_;
}

void NavPresenter::update(const NavSnapshot& snapshot) {
  road_name_.clear();
  next_road_name_.clear();
  if (snapshot.has_next_maneuver) {
    // NavSnapshot currently exposes the road associated with the next
    // maneuver, but no separate current-road field. Keep two owned copies so
    // both C pointers have an explicit, stable lifetime. A future current-road
    // field can replace road_name_ without changing moto_ui_state_t.
    // If the routing response has no short, credible street name, leave
    // the arc empty. In particular NEVER substitute the full maneuver
    // instruction (e.g. "turn right ... then continue ...").
    const auto& candidate = snapshot.next_maneuver.road_name;
    if (readable_street_name(candidate)) {
      road_name_ = candidate;
      next_road_name_ = candidate;
    }
  }

  ui_state_ = {};
  ui_state_.page = map_page(snapshot.display_page);
  ui_state_.mode = map_mode(snapshot);
  ui_state_.maneuver =
      snapshot.has_next_maneuver
          ? map_maneuver(snapshot.next_maneuver.type,
                          snapshot.next_maneuver.roundabout_exit)
          : (snapshot.state == NavState::Arrived ? MOTO_MANEUVER_ARRIVE
                                                 : MOTO_MANEUVER_STRAIGHT);
  ui_state_.traffic = map_traffic(snapshot.traffic_ahead);
  ui_state_.has_next_maneuver =
      snapshot.has_next_maneuver ? 1 : 0;
  ui_state_.distance_to_maneuver_m =
      rounded_saturated<std::uint32_t>(
          snapshot.distance_to_next_maneuver_m);
  ui_state_.remaining_distance_m =
      rounded_saturated<std::uint32_t>(snapshot.remaining_distance_m);
  ui_state_.remaining_time_s = snapshot.remaining_duration_s;
  ui_state_.route_progress_percent = progress_percent(snapshot);
  ui_state_.gps_accuracy_m =
      snapshot.has_usable_fix
          ? rounded_saturated<std::uint8_t>(snapshot.horizontal_accuracy_m)
          : 0;
  ui_state_.online = snapshot.network == NetworkState::Online ? 1 : 0;
  ui_state_.has_destination = snapshot.has_destination ? 1 : 0;
  ui_state_.has_pending_waypoints = snapshot.has_pending_waypoints ? 1 : 0;
  ui_state_.route_request_in_flight =
      snapshot.route_request_in_flight ? 1 : 0;
  ui_state_.route_identity = route_identity(snapshot.route_id);
  ui_state_.route_generation = snapshot.route_generation;
  ui_state_.route_geometry_signature = route_geometry_signature(snapshot);
  ui_state_.map_scene_revision = snapshot.map_scene_revision;
  ui_state_.maneuver_map_zoom_active =
      maneuver_zoom_available(snapshot) ? 1U : 0U;
  ui_state_.speed_kph = rounded_saturated<std::uint16_t>(
      static_cast<double>(snapshot.speed_mps) * 3.6);
  ui_state_.speed_limit_kph = snapshot.speed_limit_kph;
  ui_state_.heading_deg = normalized_heading(snapshot.heading_deg);
  // The route and roads share one rider-centred transform. Besides
  // guaranteeing exact layer alignment, this avoids repeating trigonometry
  // hundreds of times on every high-rate IMU frame.
  double curve_zoom = 1.0;
  if (experimental_curve_zoom_enabled_ &&
      snapshot.state == NavState::Navigating && snapshot.has_route_view &&
      snapshot.route_view_point_count >= 4 &&
      snapshot.route_view_point_count <= kRouteViewPointCapacity) {
    std::array<CurveZoomPoint, kRouteViewPointCapacity> points{};
    for (std::size_t i = 0; i < snapshot.route_view_point_count; ++i) {
      points[i] = {snapshot.route_view_points[i].latitude_deg,
                   snapshot.route_view_points[i].longitude_deg};
    }
    curve_zoom = experimental_curve_zoom(
        snapshot.route_view_origin.latitude_deg,
        snapshot.route_view_origin.longitude_deg,
        snapshot.heading_deg, points.data(),
        snapshot.route_view_point_count, snapshot.speed_mps >= 2.0F);
  }
  // The local 24-point route window can slide or shorten while the rider
  // is midway through a hairpin. Never let that single snapshot abruptly
  // release the zoom. Hold through the apex, then decay by distance travelled,
  // not by frames (GPS/replay cadence is irregular). This is opt-in only.
  const bool valid_fix = std::isfinite(snapshot.route_view_origin.latitude_deg) &&
      std::isfinite(snapshot.route_view_origin.longitude_deg) &&
      std::abs(snapshot.route_view_origin.latitude_deg) <= 90.0 &&
      std::abs(snapshot.route_view_origin.longitude_deg) <= 180.0;
  if (!experimental_curve_zoom_enabled_ ||
      snapshot.state != NavState::Navigating || !snapshot.has_route_view ||
      snapshot.route_view_point_count < 2 || !valid_fix) {
    curve_zoom_held_ = 1.0;
    curve_distance_since_detection_m_ = 0.0;
    curve_prev_fix_ = false;
  } else {
    if (curve_route_identity_ != ui_state_.route_identity) {
      curve_zoom_held_ = 1.0;
      curve_distance_since_detection_m_ = 0.0;
      curve_prev_fix_ = false;
      curve_route_identity_ = ui_state_.route_identity;
    }
    if (curve_prev_fix_) {
      const double lat_delta = (snapshot.route_view_origin.latitude_deg -
          curve_prev_lat_) * (kPi / 180.0) * kEarthRadiusM;
      const double lon_delta = (snapshot.route_view_origin.longitude_deg -
          curve_prev_lon_) * (kPi / 180.0) * kEarthRadiusM *
          std::cos(radians(snapshot.route_view_origin.latitude_deg));
      const double step = std::hypot(lat_delta, lon_delta);
      // Reject implausible GPS jumps rather than draining the curve hold.
      if (std::isfinite(step) && step < 25.0) {
        curve_distance_since_detection_m_ += step;
      }
    }
    curve_prev_lat_ = snapshot.route_view_origin.latitude_deg;
    curve_prev_lon_ = snapshot.route_view_origin.longitude_deg;
    curve_prev_fix_ = true;

    if (curve_zoom >= 1.5) {
      curve_zoom_held_ = std::max(curve_zoom_held_, curve_zoom);
      curve_distance_since_detection_m_ = 0.0;
    }
    // Hold for the entire apex, then progressively release over a further
    // 80 m. A continuous 1x baseline is eventually restored on straight road.
    constexpr double kHoldDistanceM = 55.0;
    constexpr double kReleaseDistanceM = 80.0;
    const double release = std::clamp(
        (curve_distance_since_detection_m_ - kHoldDistanceM) /
            kReleaseDistanceM, 0.0, 1.0);
    const double retained = 1.0 + (curve_zoom_held_ - 1.0) * (1.0 - release);
    curve_zoom = std::max(curve_zoom, retained);
    if (release >= 1.0) curve_zoom_held_ = 1.0;
  }
  const LocalBendZoom local_zoom = geometry_aware_zoom_enabled_ &&
      snapshot.state == NavState::Navigating ? local_bend_zoom(snapshot) :
                                              LocalBendZoom{};
  // A roundabout announced within 100 m must agree with the forward green
  // geometry if the window is long enough to decide. Sparse two-point routes
  // retain the established maneuver zoom rather than guessing.
  const bool allow_maneuver_zoom = maneuver_zoom_available(snapshot) &&
      (snapshot.next_maneuver.type != ManeuverType::Roundabout ||
       !local_zoom.enough_geometry || local_zoom.factor > 1.10);
  // A roundabout may remain the current maneuver at distance 0 while the
  // incoming BLE snapshot has has_next_maneuver=false. The previous behavior
  // instantly collapsed 4x to 1x at the entry/apex (11 Nov replay: 12:08:01
  // and 12:15:04), hiding the small physical circuit beneath the rider marker.
  // Retain zoom *through* the roundabout, releasing by distance rather than
  // by elapsed frames/time. All geometry uses this same transform.
  const double maneuver_zoom = allow_maneuver_zoom ?
      maneuver_zoom_factor(snapshot) : 1.0;
  double roundabout_retained = 1.0;
  auto reset_roundabout_hold = [this]() {
    roundabout_zoom_held_ = 1.0;
    roundabout_distance_since_apex_m_ = 0.0;
    roundabout_prev_fix_ = false;
  };
  if (snapshot.state != NavState::Navigating ||
      !snapshot.has_route_view || snapshot.route_view_point_count < 2 ||
      !valid_fix) {
    reset_roundabout_hold();
  } else {
    if (roundabout_route_identity_ != ui_state_.route_identity ||
        roundabout_route_generation_ != ui_state_.route_generation) {
      reset_roundabout_hold();
      roundabout_route_identity_ = ui_state_.route_identity;
      roundabout_route_generation_ = ui_state_.route_generation;
    }
    double moved_m = 0.0;
    if (roundabout_prev_fix_) {
      const double north_m =
          (snapshot.route_view_origin.latitude_deg - roundabout_prev_lat_) *
          (kPi / 180.0) * kEarthRadiusM;
      const double east_m =
          (snapshot.route_view_origin.longitude_deg - roundabout_prev_lon_) *
          (kPi / 180.0) * kEarthRadiusM *
          std::cos(radians(snapshot.route_view_origin.latitude_deg));
      moved_m = std::hypot(north_m, east_m);
      // A discontinuous fix or a replay seek must not preserve stale zoom.
      if (!std::isfinite(moved_m) || moved_m > 55.0) {
        reset_roundabout_hold();
        moved_m = 0.0;
      }
    }
    roundabout_prev_lat_ = snapshot.route_view_origin.latitude_deg;
    roundabout_prev_lon_ = snapshot.route_view_origin.longitude_deg;
    roundabout_prev_fix_ = true;
    const bool at_roundabout =
        allow_maneuver_zoom &&
        snapshot.next_maneuver.type == ManeuverType::Roundabout &&
        snapshot.distance_to_next_maneuver_m <= 30.0;
    if (at_roundabout) {
      roundabout_zoom_held_ = std::max(roundabout_zoom_held_, maneuver_zoom);
      roundabout_distance_since_apex_m_ = 0.0;
    } else if (roundabout_zoom_held_ > 1.0) {
      roundabout_distance_since_apex_m_ += moved_m;
    }
    // Keep the circuit legible through the exit and the immediate adjoining
    // road. Gradually return to 1x; subsequent maneuvers may raise it again.
    constexpr double kRoundaboutHoldDistanceM = 55.0;
    constexpr double kRoundaboutReleaseDistanceM = 85.0;
    const double release = std::clamp(
        (roundabout_distance_since_apex_m_ - kRoundaboutHoldDistanceM) /
            kRoundaboutReleaseDistanceM,
        0.0, 1.0);
    roundabout_retained =
        1.0 + (roundabout_zoom_held_ - 1.0) * (1.0 - release);
    if (release >= 1.0) roundabout_zoom_held_ = 1.0;
  }
  applied_zoom_factor_ = std::max({maneuver_zoom, curve_zoom,
                                   local_zoom.factor, roundabout_retained});
  ui_state_.maneuver_map_zoom_active =
      allow_maneuver_zoom || curve_zoom > 1.01 ||
      local_zoom.factor > 1.01 || roundabout_retained > 1.01 ? 1U : 0U;
  if (benchmark_zoom_ >= 1.0 && benchmark_zoom_ <= 4.0) {
    applied_zoom_factor_ = benchmark_zoom_;
    ui_state_.maneuver_map_zoom_active = benchmark_zoom_ > 1.0 ? 1U : 0U;
  }
  MapTransform transform = map_transform(snapshot, applied_zoom_factor_);
#ifdef __EMSCRIPTEN__
  transform.perspective_percent = moto::ui::perspective::effective_percent(
      perspective_percent_, applied_zoom_factor_, perspective_flatten_,
      valid_fix && snapshot.has_usable_fix && !snapshot.gnss_stale &&
      snapshot.has_route_view && snapshot.route_view_point_count >= 2 &&
      snapshot.state == NavState::Navigating, perspective_adaptive_);
  ui_state_.perspective_percent =
      static_cast<std::uint8_t>(transform.perspective_percent);
#endif
  project_route_view(snapshot, transform, ui_state_);
#ifdef __EMSCRIPTEN__
  // Only extend the visual route. The existing snapshot still drives zoom,
  // navigation, prediction and all other firmware-equivalent logic.
  if(transform.perspective_percent && ui_state_.route_point_count>=2 &&
     replay_extension_count_>0){
    const auto mix=[this](std::uint32_t v){
      for(int byte=0;byte<4;++byte){
        ui_state_.route_geometry_signature^=(v>>(byte*8))&0xFFU;
        ui_state_.route_geometry_signature*=16'777'619U;
      }
    };
    for(std::size_t i=0;i<replay_extension_count_ &&
        ui_state_.route_point_count<MOTO_UI_ROUTE_POINT_CAPACITY;++i){
      const auto& geo=replay_extension_[i];
      const auto p=project_map_point_precise(geo,transform);
      const auto slot=ui_state_.route_point_count++;
      ui_state_.route_points[slot]=round_projected_map_point(p);
      ui_state_.web_route_points[slot]={p.x,p.y};
      mix(static_cast<std::uint32_t>(std::lround(geo.latitude_deg*1'000'000.0)));
      mix(static_cast<std::uint32_t>(std::lround(geo.longitude_deg*1'000'000.0)));
    }
    mix(ui_state_.route_point_count);
    if(ui_state_.route_geometry_signature==0)ui_state_.route_geometry_signature=1;
  }
#endif
  project_waypoint_markers(snapshot, transform, ui_state_);
  project_speed_alert(snapshot, transform, ui_state_);
  project_road_context(snapshot, transform, ui_state_);
  ui_state_.road_name = road_name_.empty() ? nullptr : road_name_.c_str();
  ui_state_.next_road_name =
      next_road_name_.empty() ? nullptr : next_road_name_.c_str();
}

const moto_ui_state_t& NavPresenter::ui_state() const { return ui_state_; }

void NavPresenter::apply_to_lvgl() const {
  moto_nav_ui_set_state(&ui_state_);
}

}  // namespace moto::nav
