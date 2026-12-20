#include <jni.h>
#include <cmath>
#include <limits>
#include <new>
#include <cstdint>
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
float normalize_heading(jdouble heading) {
    double normalized = std::fmod(heading, 360.0);
    if (normalized < 0.0) normalized += 360.0;
    return static_cast<float>(normalized);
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
    s.heading_deg = normalize_heading(heading);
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

extern "C" JNIEXPORT jlong JNICALL
Java_com_motogps_android_jni_MotoRenderScene_nativeCreateZoom(JNIEnv*, jobject, jboolean geometry_aware) {
    auto* p = new(std::nothrow) NavPresenter();
    if (p) {
        // Keep curve zoom in both qualified profiles. The Android screen
        // enables the additional Nov17 local-bend detector; ESP32 does not.
        p->set_geometry_aware_zoom_enabled(geometry_aware == JNI_TRUE);
        p->set_experimental_curve_zoom_enabled(true);
    }
    return reinterpret_cast<jlong>(p);
}

extern "C" JNIEXPORT void JNICALL
Java_com_motogps_android_jni_MotoRenderScene_nativeDestroyZoom(JNIEnv*, jobject, jlong handle) {
    delete reinterpret_cast<NavPresenter*>(handle);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_motogps_android_jni_MotoRenderScene_nativeZoomActive(JNIEnv*, jobject, jlong handle) {
    const auto* p = reinterpret_cast<const NavPresenter*>(handle);
    return p && p->ui_state().maneuver_map_zoom_active ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jdouble JNICALL
Java_com_motogps_android_jni_MotoRenderScene_nativeZoom(
    JNIEnv* env, jobject, jlong handle, jint lat, jint lon, jdouble heading,
    jlong token, jlong generation, jint maneuver, jdouble distance,
    jdouble speed, jboolean active, jintArray route) {
    auto* p = reinterpret_cast<NavPresenter*>(handle);
    if (!p) return 1.0;
    NavSnapshot s{};
    s.route_id = std::to_string(token) + ":" + std::to_string(generation);
    s.route_generation = static_cast<std::uint32_t>(generation);
    if (active && route && valid(lat,lon) && std::isfinite(heading)) {
        const auto n=env->GetArrayLength(route);
        if (n>=4 && n%2==0 && n<=2*kRouteViewPointCapacity) {
            jint raw[2*kRouteViewPointCapacity]{};
            env->GetIntArrayRegion(route,0,n,raw);
            if (env->ExceptionCheck()) return 1.0;
            s.state=NavState::Navigating;
            s.has_destination=true;
            s.has_usable_fix=true;
            s.gnss_stale=false;
            s.has_route_view=true;
            s.heading_deg=normalize_heading(heading);
            s.speed_mps=static_cast<float>(speed);
            s.route_view_origin=point(lat,lon);
            for (jsize i=0;i<n;i+=2) {
                if (!valid(raw[i],raw[i+1])) {
                    s.has_route_view=false;
                    break;
                }
                s.route_view_points[s.route_view_point_count++]=point(raw[i],raw[i+1]);
            }
            switch (maneuver) {
                case 2: s.next_maneuver.type=ManeuverType::SlightLeft; break;
                case 3: s.next_maneuver.type=ManeuverType::Left; break;
                case 5: s.next_maneuver.type=ManeuverType::UTurnLeft; break;
                case 6: s.next_maneuver.type=ManeuverType::SlightRight; break;
                case 7: s.next_maneuver.type=ManeuverType::Right; break;
                case 10: s.next_maneuver.type=ManeuverType::Roundabout; break;
                case 12: s.next_maneuver.type=ManeuverType::Arrive; break;
                default: s.next_maneuver.type=ManeuverType::Continue; break;
            }
            s.has_next_maneuver=maneuver!=1;
            s.distance_to_next_maneuver_m=distance;
        }
    }
    // Same stateful policy as ESP32; this small policy input does not bound
    // the Android visual route or local street geometry.
    p->update(s);
    return p->applied_zoom_factor();
}

extern "C" JNIEXPORT jfloatArray JNICALL
Java_com_motogps_android_jni_MotoRenderScene_nativePerspective(
    JNIEnv* env, jobject, jfloat shortSide, jfloat anchorY, jfloat height, jint percent) {
    const auto p=moto::render::perspective(shortSide,anchorY,height,
        static_cast<unsigned>(std::max(0,percent)));
    const jfloat values[]={p.depth,p.vertical,p.max_behind};
    auto result=env->NewFloatArray(3);
    if (result) env->SetFloatArrayRegion(result,0,3,values);
    return result;
}

// Reproject cached metric segments, not geographic vertices. Write only
// finite, individually clipped screen segments plus a stroke-width factor.
// Output is caller-owned and reused; no perspective Canvas matrix is needed.
extern "C" JNIEXPORT jint JNICALL
Java_com_motogps_android_jni_MotoRenderScene_nativeScreenSegments(
    JNIEnv* env, jobject, jfloatArray segments, jfloatArray output,
    jfloat dx, jfloat dy, jfloat rotation, jfloat ppm, jfloat anchorX,
    jfloat anchorY, jfloat width, jfloat height, jfloat margin,
    jfloat depth, jfloat vertical, jfloat behind, jint firstOffset, jfloat firstFraction) {
    if (!segments || !output || !std::isfinite(dx) || !std::isfinite(dy) ||
        !std::isfinite(rotation) || !std::isfinite(ppm) || ppm<=0 ||
        !std::isfinite(anchorX) || !std::isfinite(anchorY) ||
        !std::isfinite(width) || !std::isfinite(height) || width<=0 || height<=0 ||
        !std::isfinite(margin) || margin<0 || !std::isfinite(depth) || depth<0 ||
        !std::isfinite(vertical) || vertical<=0 || !std::isfinite(behind) || behind<0)
        return 0;
    const jsize n=env->GetArrayLength(segments);
    if (n==0 || n%4 || n/4>env->GetArrayLength(output)/5 ||
        firstOffset<0 || firstOffset>=n || firstOffset%4 ||
        !std::isfinite(firstFraction) || firstFraction<0 || firstFraction>1) return 0;
    auto* in=env->GetFloatArrayElements(segments,nullptr);
    if (!in) return 0;
    auto* out=env->GetFloatArrayElements(output,nullptr);
    if (!out) {
        env->ReleaseFloatArrayElements(segments,in,JNI_ABORT);
        return 0;
    }
    const double angle=rotation*moto::render::kPi/180.0;
    const moto::render::ScreenCamera camera{
        dx,dy,float(std::sin(angle)),float(std::cos(angle)),ppm,anchorX,anchorY,
        {-anchorX-margin,-anchorY-margin,width-anchorX+margin,height-anchorY+margin},
        {depth,vertical,behind}};
    jsize count=0;
    for (jsize i=firstOffset;i<n;i+=4) {
        moto::render::Point a{},b{};
        float weight=1.0f;
        const float fraction=i==firstOffset ? firstFraction : 0.0f;
        const moto::render::Point start{in[i]+(in[i+2]-in[i])*fraction,
            in[i+1]+(in[i+3]-in[i+1])*fraction};
        if (moto::render::screen_segment(start,{in[i+2],in[i+3]},camera,a,b,weight)) {
            out[count++]=a.x; out[count++]=a.y;
            out[count++]=b.x; out[count++]=b.y; out[count++]=weight;
        }
    }
    env->ReleaseFloatArrayElements(segments,in,JNI_ABORT);
    env->ReleaseFloatArrayElements(output,out,0);
    return count;
}
