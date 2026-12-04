#pragma once
// Called only by the benchmark phase boundary with LVGL locked, after
// refresh has finished and both software workers are quiescent.
void moto_raster_profile_phase(int previous, int next);
