# Included in the pinned valhalla-mobile root project only.
function(mn06_extend_wrapper)
  if(NOT ANDROID OR NOT TARGET valhalla-wrapper OR NOT TARGET valhalla)
    message(FATAL_ERROR "MN06 requires the Android valhalla-mobile wrapper")
  endif()
  get_target_property(vtype valhalla TYPE)
  if(NOT vtype STREQUAL "STATIC_LIBRARY")
    message(FATAL_ERROR "MN06 requires the wrapper's static Valhalla target")
  endif()
  # Keep the original target, links, JNI entry points and visibility policy.
  # The additional translation unit has JNIEXPORT on its three entry points.
  target_sources(valhalla-wrapper PRIVATE "${MN06_SOURCE}/mn06.cpp")
  target_compile_features(valhalla-wrapper PRIVATE cxx_std_20)
  set_target_properties(valhalla-wrapper PROPERTIES
    LIBRARY_OUTPUT_DIRECTORY "${MN06_OUTPUT}")
  target_link_options(valhalla-wrapper PRIVATE -Wl,-z,max-page-size=16384)
endfunction()
cmake_language(DEFER CALL mn06_extend_wrapper)
