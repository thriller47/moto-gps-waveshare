#include <jni.h>
#include <cmath>
#include <vector>
#include "moto_nav_presenter.hpp"

using namespace moto::nav;
namespace {
bool valid(jint lat, jint lon) {
    return lat >= -90000000 && lat <= 90000000 &&
           lon >= -180000000 && lon <= 180000000;
}
Gcj02Point point(jint lat, jint lon) {
    return {lat / 1000000.0, lon / 1000000.0};
}
}
extern "C" JNIEXPORT jintArray JNICALL
Java_com_motogps_android_jni_MotoRenderScene_nativeProject(
    JNIEnv* env, jobject, jint lat, jint lon, jdouble heading,
    jintArray route, jintArray roads) {
    if (!route || !roads || !valid(lat, lon) || !std::isfinite(heading)) return nullptr;
    const auto nr = env->GetArrayLength(route);
    const auto nb = env->GetArrayLength(roads);
    if (nr < 4 || nr > 2 * kRouteViewPointCapacity || nr % 2 ||
        nb > 2 * kRoadContextPointCapacity + 2 * kRoadContextPolylineCapacity) return nullptr;
    std::vector<jint> r(nr), b(nb);
    env->GetIntArrayRegion(route, 0, nr, r.data());
    if (nb) env->GetIntArrayRegion(roads, 0, nb, b.data());
    if (env->ExceptionCheck()) return nullptr;
    NavSnapshot s{};
    s.state = NavState::Navigating;
    s.has_destination = true;
    s.has_usable_fix = true;
    s.has_route_view = true;
    s.heading_deg = static_cast<float>(std::fmod(heading, 360.0));
    s.route_view_origin = point(lat, lon);
    for (jsize i = 0; i < nr; i += 2) {
        if (!valid(r[i], r[i+1])) return nullptr;
        s.route_view_points[s.route_view_point_count++] = point(r[i], r[i+1]);
    }
    for (jsize i = 0; i < nb;) {
        if (nb-i < 2) return nullptr;
        const int cls = b[i++], count = b[i++];
        if (cls < 0 || cls > 5 || count < 2 ||
            count > (nb-i)/2 ||
            count > static_cast<int>(kRoadContextPointCapacity-s.road_context_point_count) ||
            s.road_context_polyline_count >= kRoadContextPolylineCapacity) return nullptr;
        auto& span = s.road_context_polylines[s.road_context_polyline_count++];
        span.first_point_index = s.road_context_point_count;
        span.point_count = static_cast<std::uint8_t>(count);
        span.road_class = static_cast<RoadContextClass>(cls);
        for (int k = 0; k < count; ++k, i += 2) {
            if (!valid(b[i], b[i+1])) return nullptr;
            s.road_context_points[s.road_context_point_count++] = point(b[i], b[i+1]);
        }
    }
    s.has_road_context = s.road_context_polyline_count > 0;
    NavPresenter presenter;
    presenter.update(s);
    const auto& u = presenter.ui_state();
    std::vector<jint> out{u.route_point_count, u.road_polyline_count};
    for (int i=0; i<u.route_point_count; ++i) {
        out.push_back(u.route_points[i].x); out.push_back(u.route_points[i].y);
    }
    for (int i=0; i<u.road_polyline_count; ++i) {
        const auto& span = u.road_polylines[i];
        out.push_back(span.road_class); out.push_back(span.point_count);
        for (int k=0; k<span.point_count; ++k) {
            const auto& p = u.road_points[span.first_point_index+k];
            out.push_back(p.x); out.push_back(p.y);
        }
    }
    auto result = env->NewIntArray(static_cast<jsize>(out.size()));
    if (result) env->SetIntArrayRegion(result, 0, static_cast<jsize>(out.size()), out.data());
    return result;
}
