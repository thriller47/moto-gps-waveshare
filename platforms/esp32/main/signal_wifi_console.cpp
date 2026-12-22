#include "signal_wifi.h"
#include "signal_serial_line.h"
#include "signal_stations.h"
#include "signal_radio_ui.h"

#include <cstdio>
#include <cstring>
#include <cstdlib>
#include <cerrno>
#include "esp_log.h"
#include "esp_heap_caps.h"
#include "nvs_flash.h"
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"

#include "signal_radio_recovery.h"
#include "esp_timer.h"

using moto::signal::RadioStatus;

namespace {
constexpr char kTag[] = "signal_console";
using Recovery = moto::signal::RadioRecovery;
std::int64_t now_ms() { return esp_timer_get_time() / 1000; }

// Laboratory-only serial provisioning. Not an end-user secure provisioning
// interface: terminal echo, monitoring tools and scrollback may expose input.
// Run on the existing ESP-IDF app_main task: no additional 4 KiB task stack.
// Never print credentials in firmware logs.
void run_console() {
  SignalWifi wifi;
  moto::signal::RadioUiControl ui;
#ifdef MOTO_SIGNAL_RADIO_TOUCH_UI
  const bool touch_ready = moto::signal::radio_ui_start(ui);
  ESP_LOGI(kTag, "Radio touch UI: %s", touch_ready ? "ready" : "unavailable");
#else
  const bool touch_ready = false;
#endif
  // Receive individual bytes promptly over the native USB Serial/JTAG VFS.
  std::setvbuf(stdin, nullptr, _IONBF, 0);
  RadioInput input;
  ESP_LOGI(kTag, "Experimental Wi-Fi console ready. Commands: wifi set, wifi test, wifi off, wifi status, radio play, radio stop");
  ESP_LOGW(kTag, "Password input may be visible in terminal history/echo; use a disposable test network");
  Recovery recovery;
  int volume = 20;
  bool shown_connected = false;
  auto cancel = [&]() {
    recovery.cancel();
    wifi.cancel_pending();
    wifi.manage_playback(false);
    if (touch_ready) moto::signal::radio_ui_status(nullptr, RadioStatus::Off, volume);
  };
  auto select_station = [&](int station) {
    if (!wifi.started()) {
      ESP_LOGW(kTag, "Connect first with wifi test");
      cancel();
      return;
    }
    wifi.manage_playback(true);
    recovery.select(station);
    if (touch_ready) {
      const bool ready = wifi.connected();
      moto::signal::radio_ui_status(moto::signal::kMp3Stations[station].name,
          ready ? RadioStatus::Starting : RadioStatus::Recovering, volume);
    }
  };
  auto service_radio = [&]() {
    const bool ready = wifi.connected();
    if (touch_ready && ready != shown_connected) {
      shown_connected = ready;
      moto::signal::radio_ui_wifi_status(ready);
    }
    if (ui.stop.load() || ui.leaving.load() || ui.play_station.load() >= 0 ||
        ui.wifi_request.load() != 0) return;
    switch (recovery.poll(now_ms(), ready, wifi.pending())) {
      case Recovery::Action::Wait: break;
      case Recovery::Action::AbortConnect:
        ESP_LOGW(kTag, "Radio recovery: DHCP/association timeout");
        wifi.cancel_pending();
        break;
      case Recovery::Action::Connect: {
        const auto err = wifi.reconnect();
        ESP_LOGI(kTag, "Radio recovery: Wi-Fi request %s", esp_err_to_name(err));
        break;
      }
      case Recovery::Action::Play: {
        const int station = recovery.station();
        const auto result = signal_radio_play_test(station, touch_ready ? &ui : nullptr,
                                                   wifi, volume, input);
        if (result == RadioResult::End || ui.stop.load() || ui.leaving.load()) {
          cancel();
          break;
        }
        const int delay = recovery.defer(now_ms(), result == RadioResult::RetryAfterAudio);
        ESP_LOGW(kTag, "Radio recovery: station=%d volume=%d retry in %d s",
                 station + 1, volume, delay);
        if (touch_ready) moto::signal::radio_ui_status(nullptr, RadioStatus::Recovering, volume);
        break;
      }
    }
  };
  while (true) {
    if (touch_ready) {
      if (ui.leaving.load()) {
        if (recovery.active()) cancel();
        vTaskDelay(pdMS_TO_TICKS(10));
        continue;
      }
      const int pending = ui.volume.exchange(-1);
      if (pending >= 0 && pending <= 100) volume = pending;
      if (ui.stop.exchange(false)) cancel();
      if (ui.wifi_request.exchange(0) > 0) {
        if (!wifi.connected() && !recovery.active()) {
          if (wifi.started()) wifi.stop();
          const esp_err_t err = wifi.start_saved();
          ESP_LOGI(kTag, "Touch Wi-Fi result: %s", esp_err_to_name(err));
        }
        moto::signal::radio_ui_wifi_status(wifi.connected());
      }
      const int next = ui.play_station.exchange(-1);
      if (next >= 0 && next < static_cast<int>(moto::signal::kMp3StationCount))
        select_station(next);
    }
    const int ch = std::getchar();
    if (ch == EOF) {
      // Empty native USB read: DO NOT discard previously received bytes.
      // The old parser reset its local buffer after each temporary EOF,
      // so longer commands were silently lost while short ones sometimes worked.
      std::clearerr(stdin);
      service_radio();
      vTaskDelay(pdMS_TO_TICKS(10));
      continue;
    }

    const auto result = input.push(static_cast<char>(ch));
    if (result == RadioInput::Result::Pending)
      continue;
    if (result == RadioInput::Result::TooLong) {
      ESP_LOGW(kTag, "Wi-Fi command too long; input dropped safely");
      continue;
    }

    // A complete newline-terminated line has arrived (including any USB
    // read gaps). Never print its contents; it may contain a password.
    ESP_LOGI(kTag, "Serial command received (%u bytes)",
             static_cast<unsigned>(input.length()));
    char* command = moto::signal::skip_spaces(input.data());
    moto::signal::trim_right(command);
    if (std::strcmp(command, "wifi status") == 0) {
      ESP_LOGI(kTag, "Wi-Fi connected: %s", wifi.connected() ? "yes" : "no");
    } else if (std::strcmp(command, "wifi off") == 0) {
      cancel();
      wifi.stop();
      if (touch_ready) moto::signal::radio_ui_wifi_status(false);
      ESP_LOGI(kTag, "Wi-Fi disabled");
    } else if (std::strcmp(command, "wifi test") == 0) {
      cancel();
      wifi.stop();
      ESP_LOGI(kTag, "Connecting to saved 2.4 GHz hotspot...");
      const esp_err_t err = wifi.start_saved();
      ESP_LOGI(kTag, "Wi-Fi connect result: %s", esp_err_to_name(err));
      if (touch_ready) moto::signal::radio_ui_wifi_status(wifi.connected());
    } else if (std::strcmp(command, "radio list") == 0) {
      for (std::size_t i = 0; i < moto::signal::kMp3StationCount; ++i) {
        ESP_LOGI(kTag, "%u: %s", static_cast<unsigned>(i + 1),
                 moto::signal::kMp3Stations[i].name);
      }
    } else if (std::strcmp(command, "radio play") == 0 ||
               std::strncmp(command, "radio play ", 11) == 0) {
      std::size_t station = 0;
      if (command[10] != '\0') {
        const char* value = command + 11;
        char* end = nullptr;
        errno = 0;
        const long index = std::strtol(value, &end, 10);
        if (errno || value == end || *end != '\0' ||
            index < 1 ||
            index > static_cast<long>(moto::signal::kMp3StationCount)) {
          ESP_LOGW(kTag, "Station must be 1..%u; use radio list",
                   static_cast<unsigned>(moto::signal::kMp3StationCount));
          input.clear();
          continue;
        }
        station = static_cast<std::size_t>(index - 1);
      }
      select_station(static_cast<int>(station));
    } else if (std::strcmp(command, "radio stop") == 0) {
      cancel();
      ESP_LOGI(kTag, "Radio stopped, automatic recovery cancelled");
    } else if (std::strncmp(command, "radio volume ", 13) == 0 && recovery.active()) {
      const char* value = command + 13;
      char* end = nullptr;
      errno = 0;
      const long level = std::strtol(value, &end, 10);
      if (!errno && end != value && *end == '\0' && level >= 0 && level <= 100) {
        volume = static_cast<int>(level);
        if (touch_ready) moto::signal::radio_ui_status(nullptr, RadioStatus::Recovering, volume);
      }
    } else if (std::strncmp(command, "wifi set ", 9) == 0) {
      char* ssid = nullptr;
      char* password = nullptr;
      if (!moto::signal::parse_wifi_credentials(command + 9, ssid, password)) {
        ESP_LOGW(kTag, "Syntax: wifi set SSID|PASSWORD (spaces allowed in SSID)");
      } else {
        const esp_err_t err = wifi.save_credentials(ssid, password);
        ESP_LOGI(kTag, "Wi-Fi credential storage: %s", esp_err_to_name(err));
      }
    } else if (std::strcmp(command, "wifi help") == 0 ||
               std::strcmp(command, "wifi set") == 0) {
      ESP_LOGI(kTag, "Commands: wifi status, wifi set SSID|PASSWORD, wifi test, radio list, radio play N, radio stop, radio volume 0..100 (during playback), wifi off");
    } else {
      ESP_LOGW(kTag, "Unknown Wi-Fi command (length=%u). Send 'wifi help'",
               static_cast<unsigned>(std::strlen(command)));
    }
    input.clear();  // Also erase the parsed password from RAM.
  }
}
}  // namespace

// This is intentionally a standalone radio diagnostics boot mode. The GPS
// UI and NimBLE are never started in this mode, so Wi-Fi has the internal
// heap required by ESP-IDF. A later, proper mode-switch UI is still needed.
void signal_run_wifi_console() {
  ESP_LOGW(kTag, "SIGNAL RADIO WI-FI LAB MODE: GPS UI and BLE are disabled for this boot");
  ESP_LOGI(kTag, "Before Wi-Fi: internal free=%u largest=%u, PSRAM free=%u",
           static_cast<unsigned>(heap_caps_get_free_size(MALLOC_CAP_INTERNAL | MALLOC_CAP_8BIT)),
           static_cast<unsigned>(heap_caps_get_largest_free_block(MALLOC_CAP_INTERNAL | MALLOC_CAP_8BIT)),
           static_cast<unsigned>(heap_caps_get_free_size(MALLOC_CAP_SPIRAM | MALLOC_CAP_8BIT)));
  const esp_err_t err = nvs_flash_init();
  if (err != ESP_OK) {
    ESP_LOGE(kTag, "NVS initialization failed: %s; refusing to erase saved data",
             esp_err_to_name(err));
    return;
  }
  run_console();  // Intentionally runs forever on the already allocated main stack.
}
