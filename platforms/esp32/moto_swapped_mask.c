/* L3: exact full-opacity masked RGB565_SWAPPED fill, wide rows only.
 * No SIMD, no lookup table, no altered alpha/color arithmetic.
 * Transparent runs never access the destination. Opaque runs use aligned
 * 32-bit stores; all mixed pixels use the pinned LVGL primitive. */
#include "moto_swapped_mask_hooks.h"
#include "../../third_party/lvgl/src/draw/sw/blend/lv_draw_sw_blend_to_rgb565_swapped.h"
#include "esp_attr.h"
#include <stdbool.h>
#include <stdint.h>
#include <string.h>

#if !CONFIG_IDF_TARGET_ESP32S3 || !LV_DRAW_SW_SUPPORT_RGB565_SWAPPED
#error "L3 requires ESP32-S3 and LVGL swapped software RGB565"
#endif

/* Boot-only writer, before any display is registered. Immutable thereafter. */
static bool enabled;

static inline __attribute__((always_inline))
void pixel(uint16_t *d, uint8_t a, uint16_t color, uint32_t fg)
{
    if(a == 0) return;
    if(a >= LV_OPA_MAX) {
        *d = color;
    } else {
        uint16_t p = lv_color_swap_16(*d);
        LV_COLOR_MIX_16_TO_16_PREPARED(p, fg, p, a);
        *d = lv_color_swap_16(p);
    }
}

static inline __attribute__((always_inline))
void opaque16(uint16_t *d, uint16_t color, uint32_t pair)
{
    /* The 16-pixel region is known valid. Unaligned halfword starts need
     * only a scalar head/tail; never perform unaligned word stores. */
    unsigned n = 16;
    if((uintptr_t)d & 3u) {
        *d++ = color;
        --n;
    }
    lv_draw_sw_word_t *words = (lv_draw_sw_word_t *)d;
    for(unsigned i = 0; i < n / 2; ++i) words[i].u32 = pair;
    if(n & 1u) d[n - 1] = color;
}

static inline __attribute__((always_inline))
void mixed4(uint16_t *d, const uint8_t *m, uint32_t word,
            uint16_t color, uint32_t fg)
{
    if(word == 0) return;
    if(word == UINT32_MAX) {
        d[0] = color; d[1] = color; d[2] = color; d[3] = color;
        return;
    }
    pixel(d, m[0], color, fg);
    pixel(d + 1, m[1], color, fg);
    pixel(d + 2, m[2], color, fg);
    pixel(d + 3, m[3], color, fg);
}

lv_result_t moto_swapped_mask_fill(lv_draw_sw_blend_fill_dsc_t *dsc)
{
    if(!enabled || !dsc || !dsc->dest_buf || !dsc->mask_buf ||
       dsc->dest_w < 32 || dsc->dest_w > INT32_MAX / 2 ||
       dsc->dest_h <= 0 || dsc->opa < LV_OPA_MAX ||
       dsc->dest_stride < dsc->dest_w * 2 || (dsc->dest_stride & 1) ||
       ((uintptr_t)dsc->dest_buf & 1u) || dsc->mask_stride < dsc->dest_w)
        return LV_RESULT_INVALID;

    const int32_t w = dsc->dest_w, h = dsc->dest_h;
    const uint16_t native = lv_color_to_u16(dsc->color);
    const uint16_t color = lv_color_swap_16(native);
    const uint32_t fg = LV_COLOR_MIX_16_PREPARE(native);
    const uint32_t pair = (uint32_t)color | ((uint32_t)color << 16);
    uint8_t *dst_bytes = dsc->dest_buf;
    const uint8_t *mask = dsc->mask_buf;
    for(int32_t y = 0; y < h; ++y) {
        uint16_t *dst = (uint16_t *)dst_bytes;
        int32_t x = 0;
        for(; x < w && ((uintptr_t)(mask + x) & 3u); ++x)
            pixel(dst + x, mask[x], color, fg);
        for(; x <= w - 16; x += 16) {
            /* Same alias-safe word type used by upstream; all reads
             * aligned and bounded by the current mask row. */
            const lv_draw_sw_word_t *p = (const lv_draw_sw_word_t *)(mask + x);
            const uint32_t a = p[0].u32, b = p[1].u32;
            const uint32_t c = p[2].u32, d = p[3].u32;
            if((a | b | c | d) == 0) continue;
            if((a & b & c & d) == UINT32_MAX) {
                opaque16(dst + x, color, pair);
                continue;
            }
            mixed4(dst + x, mask + x, a, color, fg);
            mixed4(dst + x + 4, mask + x + 4, b, color, fg);
            mixed4(dst + x + 8, mask + x + 8, c, color, fg);
            mixed4(dst + x + 12, mask + x + 12, d, color, fg);
        }
        for(; x <= w - 4; x += 4) {
            const uint32_t word = ((const lv_draw_sw_word_t *)(mask + x))->u32;
            mixed4(dst + x, mask + x, word, color, fg);
        }
        for(; x < w; ++x) pixel(dst + x, mask[x], color, fg);
        if(y + 1 < h) {
            dst_bytes += dsc->dest_stride;
            mask += dsc->mask_stride;
        }
    }
    return LV_RESULT_OK;
}

/* Static bounded PSRAM; test complete buffers, not just output rectangles.
 * Compare against the actual upstream entrypoint with the hook disabled.
 * Failure leaves the hook disabled for the entire boot. */
enum { N = 512 };
EXT_RAM_BSS_ATTR __attribute__((aligned(16))) static uint16_t ref_buf[N];
EXT_RAM_BSS_ATTR __attribute__((aligned(16))) static uint16_t fast_buf[N];
EXT_RAM_BSS_ATTR __attribute__((aligned(16))) static uint8_t mask_buf[N];

int moto_swapped_mask_selftest(void)
{
    static const int widths[] = {1, 15, 31, 32, 33, 47, 48, 63, 64, 65, 127, 128, 129};
    unsigned cases = 0;
    uint32_t rng = 0x933f512du;
    enabled = false;
    for(unsigned wi = 0; wi < sizeof(widths) / sizeof(widths[0]); ++wi) {
        const int w = widths[wi];
        for(int off = 0; off < 8; ++off) {
            for(int pad = 0; pad <= 5; pad += 5) {
                for(int pattern = 0; pattern < 9; ++pattern) {
                    ++cases;
                    const uint32_t initial_seed = rng;
                    for(int i = 0; i < N; ++i) {
                        rng = rng * 1664525u + 1013904223u;
                        ref_buf[i] = fast_buf[i] = (uint16_t)(rng >> 16);
                        switch(pattern) {
                            case 0: mask_buf[i] = 0; break;
                            case 1: mask_buf[i] = 255; break;
                            case 2: mask_buf[i] = (uint8_t)(rng >> 24); break;
                            case 3: mask_buf[i] = i % 43 < 31 ? 0 : (uint8_t)(rng >> 24); break;
                            case 4: mask_buf[i] = i % 43 < 31 ? 255 : (uint8_t)(rng >> 24); break;
                            case 5: mask_buf[i] = (uint8_t)(i & 255); break;
                            case 6: mask_buf[i] = (i & 1) ? LV_OPA_MAX : LV_OPA_MAX - 1; break;
                            default: mask_buf[i] = (uint8_t)(rng >> 24); break;
                        }
                    }
                    lv_draw_sw_blend_fill_dsc_t dsc = {0};
                    dsc.dest_buf = ref_buf + 8 + off;
                    dsc.dest_w = w;
                    dsc.dest_h = 3;
                    dsc.dest_stride = (w + pad) * 2;
                    dsc.mask_buf = pattern == 8 ? NULL : mask_buf + 8 + (off & 3);
                    dsc.mask_stride = w + pad;
                    dsc.opa = pattern == 7 ? 123 : LV_OPA_COVER;
                    dsc.color = lv_color_make((uint8_t)(rng >> 24),
                                              (uint8_t)(rng >> 16), (uint8_t)(rng >> 8));
                    enabled = false;
                    lv_draw_sw_blend_color_to_rgb565_swapped(&dsc);
                    dsc.dest_buf = fast_buf + 8 + off;
                    enabled = true;
                    const bool should_accept = w >= 32 && pattern < 7;
                    /* Check the direct hook on a pristine copy. Then
                     * restore and compare through the upstream entrypoint. */
                    const lv_result_t result = moto_swapped_mask_fill(&dsc);
                    if((result == LV_RESULT_OK) != should_accept ||
                       (should_accept && memcmp(ref_buf, fast_buf, sizeof(ref_buf)) != 0)) {
                        enabled = false;
                        return -(int)cases;
                    }
                    // Restore the original background via a saved PRNG seed.
                    uint32_t restore = initial_seed;
                    for(int i = 0; i < N; ++i) {
                        restore = restore * 1664525u + 1013904223u;
                        fast_buf[i] = (uint16_t)(restore >> 16);
                    }
                    lv_draw_sw_blend_color_to_rgb565_swapped(&dsc);
                    if(memcmp(ref_buf, fast_buf, sizeof(ref_buf)) != 0) {
                        enabled = false;
                        return -(int)cases;
                    }
                }
            }
        }
    }
    enabled = true;
    return (int)cases;
}
