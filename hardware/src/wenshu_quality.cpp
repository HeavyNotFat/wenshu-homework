#include "wenshu_quality.h"

#include <Preferences.h>

namespace {

constexpr const char *kNamespace = "wenshu_cfg";
constexpr const char *kScanResKey = "scan_res";
constexpr const char *kViewResKey = "view_res";
// 3.2 的旧键只用于升级迁移，保留不删，降级回 3.2 时仍可读取。
constexpr const char *kLegacyScanFastKey = "scan_fast";
constexpr const char *kLegacyViewFastKey = "view_fast";
constexpr const char *kDefaultScanId = "VGA";
constexpr const char *kDefaultViewId = "QQVGA";
constexpr const char *kFallbackScanId = "VGA";
constexpr const char *kFallbackViewId = "QQVGA";
constexpr uint32_t kFastXclk = 20000000;

const ScannerResolution kResolutions[] = {
    {"96X96", 96, 96, FRAMESIZE_96X96, kFastXclk, 2},
    {"128X128", 128, 128, FRAMESIZE_128X128, kFastXclk, 2},
    {"QQVGA", 160, 120, FRAMESIZE_QQVGA, kFastXclk, 2},
    {"QCIF", 176, 144, FRAMESIZE_QCIF, kFastXclk, 2},
    {"HQVGA", 240, 176, FRAMESIZE_HQVGA, kFastXclk, 2},
    {"240X240", 240, 240, FRAMESIZE_240X240, kFastXclk, 2},
    {"QVGA", 320, 240, FRAMESIZE_QVGA, kFastXclk, 2},
    {"320X320", 320, 320, FRAMESIZE_320X320, kFastXclk, 2},
    {"CIF", 400, 296, FRAMESIZE_CIF, kFastXclk, 2},
    {"HVGA", 480, 320, FRAMESIZE_HVGA, kFastXclk, 2},
    {"VGA", 640, 480, FRAMESIZE_VGA, kFastXclk, 2},
    // 800x600 以上在 BLE 同时工作时 20MHz 出现过取帧超时，统一降到 10MHz。
    {"SVGA", 800, 600, FRAMESIZE_SVGA, 10000000, 1},
    {"XGA", 1024, 768, FRAMESIZE_XGA, 10000000, 1},
    {"HD", 1280, 720, FRAMESIZE_HD, 10000000, 1},
    {"SXGA", 1280, 1024, FRAMESIZE_SXGA, 10000000, 1},
    // UXGA 与 BLE/网络同时运行时必须降低 PCLK；6MHz 已实测稳定。
    {"UXGA", 1600, 1200, FRAMESIZE_UXGA, 6000000, 1},
};

Preferences preferences;
bool preferencesReady = false;
const ScannerResolution *scanResolution = nullptr;
const ScannerResolution *viewResolution = nullptr;
bool scanDirty = false;
bool viewDirty = false;
bool scanApplyRequested = false;

const ScannerResolution &resolutionByIdOrDefault(const char *id) {
  const ScannerResolution *found = scannerFindResolution(String(id));
  return found != nullptr ? *found : kResolutions[0];
}

/** 旧 App 只认识 fast/max，按面积给一个兼容显示值。 */
const char *legacyModeName(const ScannerResolution &resolution) {
  return static_cast<uint32_t>(resolution.width) * resolution.height <= 640UL * 480UL
             ? "fast" : "max";
}

String normalize(String value) {
  value.trim();
  value.toUpperCase();
  return value;
}

bool setResolution(const char *id, const ScannerResolution *&target, bool &dirty,
                   bool &valid) {
  valid = false;
  const ScannerResolution *found = scannerFindResolution(String(id));
  if (found == nullptr) {
    return false;
  }
  valid = true;
  if (found == target) {
    return false;
  }
  target = found;
  dirty = true;
  return true;
}

}  // namespace

void scannerQualityBegin() {
  preferencesReady = preferences.begin(kNamespace, false);
  if (!preferencesReady) {
    scanResolution = scannerFindResolution(String(kDefaultScanId));
    viewResolution = scannerFindResolution(String(kDefaultViewId));
    Serial.println("Quality: NVS unavailable, using defaults");
    return;
  }

  String scanId;
  bool migrateScan = false;
  if (preferences.isKey(kScanResKey)) {
    scanId = preferences.getString(kScanResKey, "");
  } else if (preferences.isKey(kLegacyScanFastKey)) {
    scanId = preferences.getBool(kLegacyScanFastKey, true) ? "VGA" : "UXGA";
    migrateScan = true;
  } else {
    scanId = kDefaultScanId;
    migrateScan = true;
  }
  const ScannerResolution *loadedScan = scannerFindResolution(scanId);
  if (loadedScan == nullptr) {
    loadedScan = scannerFindResolution(String(kDefaultScanId));
    migrateScan = true;
  }
  scanResolution = loadedScan;
  if (migrateScan) {
    scanDirty = true;
  }

  String viewId;
  bool migrateView = false;
  if (preferences.isKey(kViewResKey)) {
    viewId = preferences.getString(kViewResKey, "");
  } else if (preferences.isKey(kLegacyViewFastKey)) {
    // 旧流畅档现在映射到最低延迟的 QQVGA，最大化解决取景卡顿。
    viewId = preferences.getBool(kLegacyViewFastKey, true) ? "QQVGA" : "UXGA";
    migrateView = true;
  } else {
    viewId = kDefaultViewId;
    migrateView = true;
  }
  const ScannerResolution *loadedView = scannerFindResolution(viewId);
  if (loadedView == nullptr) {
    loadedView = scannerFindResolution(String(kDefaultViewId));
    migrateView = true;
  }
  viewResolution = loadedView;
  if (migrateView) {
    viewDirty = true;
  }

  Serial.printf("Quality: scanRes=%s viewRes=%s\n", scanResolution->id, viewResolution->id);
  scannerPersistResolutionSettings();
}

size_t scannerResolutionCount() {
  return sizeof(kResolutions) / sizeof(kResolutions[0]);
}

const ScannerResolution &scannerResolutionAt(size_t index) {
  if (index >= scannerResolutionCount()) {
    return *scannerFindResolution(String(kDefaultScanId));
  }
  return kResolutions[index];
}

const ScannerResolution *scannerFindResolution(const String &id) {
  const String wanted = normalize(id);
  for (const ScannerResolution &resolution : kResolutions) {
    if (wanted == resolution.id) {
      return &resolution;
    }
  }
  return nullptr;
}

const ScannerResolution &scannerScanResolution() {
  return scanResolution != nullptr ? *scanResolution : resolutionByIdOrDefault(kDefaultScanId);
}

const ScannerResolution &scannerViewResolution() {
  return viewResolution != nullptr ? *viewResolution : resolutionByIdOrDefault(kDefaultViewId);
}

const char *scannerScanLegacyModeName() {
  return legacyModeName(scannerScanResolution());
}

const char *scannerViewLegacyModeName() {
  return legacyModeName(scannerViewResolution());
}

bool scannerSetScanLegacyMode(const String &value, bool &valid) {
  const String mode = normalize(value);
  valid = (mode == "FAST" || mode == "MAX");
  if (!valid) {
    return false;
  }
  return scannerSetScanResolution(mode == "FAST" ? "VGA" : "UXGA", valid);
}

bool scannerSetViewLegacyMode(const String &value, bool &valid) {
  const String mode = normalize(value);
  valid = (mode == "FAST" || mode == "MAX");
  if (!valid) {
    return false;
  }
  return scannerSetViewResolution(mode == "FAST" ? "QQVGA" : "UXGA", valid);
}

bool scannerSetScanResolution(const String &id, bool &valid) {
  const bool changed = setResolution(id.c_str(), scanResolution, scanDirty, valid);
  if (changed) {
    Serial.printf("Quality: scanRes -> %s\n", scannerScanResolution().id);
  }
  return changed;
}

bool scannerSetViewResolution(const String &id, bool &valid) {
  const bool changed = setResolution(id.c_str(), viewResolution, viewDirty, valid);
  if (changed) {
    Serial.printf("Quality: viewRes -> %s\n", scannerViewResolution().id);
  }
  return changed;
}

void scannerRequestScanResolutionApply() {
  scanApplyRequested = true;
}

bool scannerTakeScanResolutionApplyRequest() {
  if (!scanApplyRequested) {
    return false;
  }
  scanApplyRequested = false;
  return true;
}

void scannerPersistResolutionSettings() {
  if (!preferencesReady) {
    return;
  }
  if (scanDirty && scanResolution != nullptr) {
    scanDirty = false;
    const ScannerResolution *saving = scanResolution;
    preferences.putString(kScanResKey, saving->id);
    if (saving != scanResolution) {
      scanDirty = true;
    }
  }
  if (viewDirty && viewResolution != nullptr) {
    viewDirty = false;
    const ScannerResolution *saving = viewResolution;
    preferences.putString(kViewResKey, saving->id);
    if (saving != viewResolution) {
      viewDirty = true;
    }
  }
}
