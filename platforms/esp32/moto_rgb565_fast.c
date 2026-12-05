/* ESP32-S3 experiment: exact LVGL 9.6 RGB565 fill paths.
 * The PIE store instructions are documented by Espressif; no copied
 * vendor assembly, no arithmetic approximation, no IRQ masking. */
#include "moto_rgb565_fast_hooks.h"
#include "../../third_party/lvgl/src/draw/sw/blend/lv_draw_sw_blend_to_rgb565.h"
#include "esp_attr.h"
#include <stdbool.h>
#include <stdint.h>
#include <string.h>

#if !CONFIG_IDF_TARGET_ESP32S3 || !LV_DRAW_SW_SUPPORT_RGB565
#error "RGB565 fast path requires ESP32-S3 and LVGL software RGB565"
#endif
/* Set only by the boot selftest, before any display/refresh is started.
 * Both raster workers thereafter read it without modifications. */
static bool fast_enabled;

static inline __attribute__((always_inline))
void fill_span(uint16_t *dst, int32_t n, uint16_t color)
{
    while(n && ((uintptr_t)dst & 15u)) {
        *dst++ = color;
        --n;
    }
    if(n >= 8) {
        uint32_t pair = (uint32_t)color | ((uint32_t)color << 16);
        int32_t blocks = n / 8;
        n %= 8;
        /* One asm block; q0 is a PIE register not allocated by C GCC.
         * All vector stores are 16-byte aligned, entirely inside dst.
         * Xtensa windowed ABI treats q registers as caller-saved;
         * IDF CP3 context save/restore covers task preemption. */
        __asm__ volatile(
            "ee.movi.32.q q0, %[pair], 0\n\t"
            "ee.movi.32.q q0, %[pair], 1\n\t"
            "ee.movi.32.q q0, %[pair], 2\n\t"
            "ee.movi.32.q q0, %[pair], 3\n\t"
            "1:\n\t"
            "ee.vst.128.ip q0, %[dst], 16\n\t"
            "addi %[blocks], %[blocks], -1\n\t"
            "bnez %[blocks], 1b\n\t"
            : [dst] "+&r"(dst), [blocks] "+&r"(blocks)
            : [pair] "r"(pair)
            : "memory");
    }
    while(n--) *dst++ = color;
}

static inline __attribute__((always_inline))
void mask_pixel(uint16_t *dst, uint8_t a, uint16_t color, uint32_t fg_prep)
{
    if(a == 0) return;
    if(a >= LV_OPA_MAX) *dst = color;
    else LV_COLOR_MIX_16_TO_16_PREPARED(*dst, fg_prep, *dst, a);
}

static inline __attribute__((always_inline))
void mask_word(uint16_t *dst, const uint8_t *mask, uint32_t word,
               uint16_t color, uint32_t fg_prep)
{
    if(word == 0) return;
    if(word == UINT32_MAX) {
        dst[0] = color; dst[1] = color; dst[2] = color; dst[3] = color;
        return;
    }
    mask_pixel(dst + 0, mask[0], color, fg_prep);
    mask_pixel(dst + 1, mask[1], color, fg_prep);
    mask_pixel(dst + 2, mask[2], color, fg_prep);
    mask_pixel(dst + 3, mask[3], color, fg_prep);
}

static bool eligible(const lv_draw_sw_blend_fill_dsc_t *dsc)
{
    return fast_enabled && dsc->dest_buf && dsc->dest_w >= 32 &&
           dsc->dest_w <= INT32_MAX / 2 && dsc->dest_h > 0 &&
           dsc->dest_stride >= dsc->dest_w * 2 &&
           !(dsc->dest_stride & 1) && !((uintptr_t)dsc->dest_buf & 1u) &&
           dsc->opa >= LV_OPA_MAX;
}

lv_result_t moto_rgb565_fast_fill(lv_draw_sw_blend_fill_dsc_t *dsc)
{
    if(!eligible(dsc) || dsc->mask_buf) return LV_RESULT_INVALID;
    uint8_t *dst = dsc->dest_buf;
    const uint16_t color = lv_color_to_u16(dsc->color);
    int32_t w = dsc->dest_w, h = dsc->dest_h;
    if(dsc->dest_stride == w * 2 && h <= INT32_MAX / w) {
        w *= h;
        h = 1;
    }
    for(int32_t y = 0; y < h; ++y) {
        fill_span((uint16_t *)dst, w, color);
        if(y + 1 < h) dst += dsc->dest_stride;
    }
    return LV_RESULT_OK;
}

lv_result_t moto_rgb565_fast_mask(lv_draw_sw_blend_fill_dsc_t *dsc)
{
    if(!eligible(dsc) || !dsc->mask_buf || dsc->mask_stride < dsc->dest_w)
        return LV_RESULT_INVALID;
    const int32_t w = dsc->dest_w, h = dsc->dest_h;
    const uint16_t color = lv_color_to_u16(dsc->color);
    const uint32_t fg_prep = LV_COLOR_MIX_16_PREPARE(color);
    uint8_t *dst_bytes = dsc->dest_buf;
    const uint8_t *mask = dsc->mask_buf;
    for(int32_t y = 0; y < h; ++y) {
        uint16_t *dst = (uint16_t *)dst_bytes;
        int32_t x = 0;
        /* The same union used by LVGL avoids strict-aliasing violations.
         * Read whole words only after alignment and within the row. */
        for(; x < w && ((uintptr_t)(mask + x) & 3u); ++x)
            mask_pixel(dst + x, mask[x], color, fg_prep);
        for(; x <= w - 16; x += 16) {
            const lv_draw_sw_word_t *p = (const lv_draw_sw_word_t *)(mask + x);
            const uint32_t a = p[0].u32, b = p[1].u32, c = p[2].u32, d = p[3].u32;
            if((a | b | c | d) == 0) continue;
            if((a & b & c & d) == UINT32_MAX) {
                fill_span(dst + x, 16, color);
                continue;
            }
            mask_word(dst + x, mask + x, a, color, fg_prep);
            mask_word(dst + x + 4, mask + x + 4, b, color, fg_prep);
            mask_word(dst + x + 8, mask + x + 8, c, color, fg_prep);
            mask_word(dst + x + 12, mask + x + 12, d, color, fg_prep);
        }
        for(; x <= w - 4; x += 4) {
            const uint32_t a = ((const lv_draw_sw_word_t *)(mask + x))->u32;
            mask_word(dst + x, mask + x, a, color, fg_prep);
        }
        for(; x < w; ++x) mask_pixel(dst + x, mask[x], color, fg_prep);
        if(y + 1 < h) {
            dst_bytes += dsc->dest_stride;
            mask += dsc->mask_stride;
        }
    }
    return LV_RESULT_OK;
}

/* Static bounded PSRAM test buffers, no heap allocations or large main
 * task stack frame. Compare the full destination, including canaries,
 * against the actual upstream function with our hooks disabled.
 * Tests cover narrow fallback, aligned/unaligned rows, dense/padded
 * stride, transparent/opaque/mixed masks and overall opacity fallback. */
enum { TEST_PIXELS = 512 };
EXT_RAM_BSS_ATTR __attribute__((aligned(16))) static uint16_t ref_buf[TEST_PIXELS];
EXT_RAM_BSS_ATTR __attribute__((aligned(16))) static uint16_t opt_buf[TEST_PIXELS];
EXT_RAM_BSS_ATTR __attribute__((aligned(16))) static uint8_t mask_buf[TEST_PIXELS];

int moto_rgb565_fast_selftest(void)
{
    static const int widths[] = {1, 15, 31, 32, 33, 47, 64, 65, 127, 128, 129};
    unsigned cases = 0;
    uint32_t rng = 0x7d36b149u;
    for(unsigned wi = 0; wi < sizeof(widths)/sizeof(widths[0]); ++wi) {
        int w = widths[wi];
        for(int off = 0; off < 8; ++off) {
            for(int pad = 0; pad <= 5; pad += 5) {
                for(int pattern = 0; pattern < 7; ++pattern) {
                    ++cases;
                    for(int i = 0; i < TEST_PIXELS; ++i) {
                        rng = rng * 1664525u + 1013904223u;
                        ref_buf[i] = (uint16_t)(rng >> 16);
                        opt_buf[i] = ref_buf[i];
                        switch(pattern) {
                            case 1: mask_buf[i] = 0; break;
                            case 2: mask_buf[i] = 255; break;
                            case 3: mask_buf[i] = (uint8_t)(rng >> 24); break;
                            case 4: mask_buf[i] = (i % 41 < 30) ? 0 : (uint8_t)(rng >> 24); break;
                            case 5: mask_buf[i] = (i % 43 < 31) ? 255 : (uint8_t)(rng >> 24); break;
                            default: mask_buf[i] = (uint8_t)(rng >> 24); break;
                        }
                    }
                    lv_draw_sw_blend_fill_dsc_t dsc = {0};
                    dsc.dest_buf = ref_buf + 8 + off;
                    dsc.dest_w = w;
                    dsc.dest_h = 3;
                    dsc.dest_stride = (w + pad) * 2;
                    dsc.mask_buf = pattern == 0 ? NULL : mask_buf + 8 + (off & 3);
                    dsc.mask_stride = w + pad;
                    dsc.color = lv_color_make((uint8_t)(rng >> 24),
                                              (uint8_t)(rng >> 16), (uint8_t)(rng >> 8));
                    dsc.opa = pattern == 6 ? 123 : LV_OPA_COVER;
                    fast_enabled = false;
                    lv_draw_sw_blend_color_to_rgb565(&dsc);
                    dsc.dest_buf = opt_buf + 8 + off;
                    fast_enabled = true;
                    /* For eligible inputs insist that the fast routine
                     * accepted them. For the others test real fallback. */
                    lv_result_t result = pattern == 0
                        ? moto_rgb565_fast_fill(&dsc) : moto_rgb565_fast_mask(&dsc);
                    const bool should_accept = w >= 32 && pattern != 6;
                    if((result == LV_RESULT_OK) != should_accept) {
                        fast_enabled = false;
                        return -(int)cases;
                    }
                    if(result == LV_RESULT_INVALID) lv_draw_sw_blend_color_to_rgb565(&dsc);
                    if(memcmp(ref_buf, opt_buf, sizeof(ref_buf)) != 0) {
                        fast_enabled = false;
                        return -(int)cases;
                    }
                }
            }
        }
    }
    fast_enabled = true;
    return (int)cases;
}
