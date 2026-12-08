#include <jni.h>
#include <cmath>
#include <limits>
#include <vector>
#include "moto_nav_presenter.hpp"
#include "moto_render_core.hpp"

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
    // D1 camera corrections and full-route projection use the same fixed scale.
    // D3 will introduce a shared dynamic zoom explicitly.
    presenter.set_benchmark_zoom(1.0);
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

extern "C" JNIEXPORT jfloatArray JNICALL
Java_com_motogps_android_jni_MotoRenderScene_nativeFullRoute(
    JNIEnv* env, jobject, jint lat, jint lon, jdouble heading, jintArray route) {
    if (!route || !valid(lat,lon) || !std::isfinite(heading)) return nullptr;
    const jsize n=env->GetArrayLength(route);
    if (n<4 || n%2) return nullptr;
    std::vector<jint> raw(n);
    env->GetIntArrayRegion(route,0,n,raw.data());
    if (env->ExceptionCheck()) return nullptr;
    std::vector<Gcj02Point> points;
    points.reserve(n/2);
    for (jsize i=0;i<n;i+=2) {
        if (!valid(raw[i],raw[i+1])) return nullptr;
        points.push_back(point(raw[i],raw[i+1]));
    }
    const auto segments=project_full_route_segments(point(lat,lon),heading,points);
    if (segments.size()>static_cast<std::size_t>(std::numeric_limits<jsize>::max())) return nullptr;
    auto result=env->NewFloatArray(static_cast<jsize>(segments.size()));
    if (result && !segments.empty()) env->SetFloatArrayRegion(result,0,static_cast<jsize>(segments.size()),segments.data());
    return result;
}

// Packed independent blocks: [count, latE6, lonE6, ...] repeated.
// Block bounds are selected by the Android cache before crossing JNI.
extern "C" JNIEXPORT jfloatArray JNICALL
Java_com_motogps_android_jni_MotoRenderScene_nativeMetricSegments(
    JNIEnv* env, jobject, jdouble lat, jdouble lon, jdouble heading,
    jdouble radius, jintArray packed) {
    if (!packed || !std::isfinite(lat) || !std::isfinite(lon) ||
        lat < -90.0 || lat > 90.0 || lon < -180.0 || lon > 180.0 ||
        !std::isfinite(heading) || !std::isfinite(radius) || radius <= 0.0) return nullptr;
    const jsize n = env->GetArrayLength(packed);
    std::vector<jint> raw(n);
    if (n) env->GetIntArrayRegion(packed,0,n,raw.data());
    if (env->ExceptionCheck()) return nullptr;
    const auto t = moto::render::make_transform(lat,lon,heading,1.0,1.0,0.0f,0.0f);
    const moto::render::Rect rect{-radius,-radius,radius,radius};
    std::vector<float> output;
    for (jsize i=0; i<n;) {
        const jint count=raw[i++];
        if (count<2 || count>65 || count>(n-i)/2) return nullptr;
        moto::render::Point previous{};
        for (jint j=0; j<count; ++j) {
            const jint y=raw[i++], x=raw[i++];
            if (!valid(y,x)) return nullptr;
            const auto next=moto::render::project(t,y/1000000.0,x/1000000.0);
            moto::render::Point a{},b{};
            if (j && moto::render::clip_segment(previous,next,rect,a,b)) {
                output.insert(output.end(),{a.x,a.y,b.x,b.y});
            }
            previous=next;
        }
    }
    if (output.size()>static_cast<std::size_t>(std::numeric_limits<jsize>::max())) return nullptr;
    auto result=env->NewFloatArray(static_cast<jsize>(output.size()));
    if (result && !output.empty()) env->SetFloatArrayRegion(result,0,
        static_cast<jsize>(output.size()),output.data());
    return result;
}
