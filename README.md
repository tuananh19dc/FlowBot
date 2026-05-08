# FlowBot — Word Connect Automation Bot
## Architecture & Integration Guide

---

## Project Structure

```
FlowBot/
├── AndroidManifest.xml
├── build.gradle
├── res/
│   └── xml/
│       └── accessibility_service_config.xml
└── src/
    ├── model/
    │   └── Models.kt               ← Shared data classes
    ├── engine/
    │   ├── Trie.kt                 ← MODULE 3A: Optimised prefix tree
    │   └── DictionaryEngine.kt     ← MODULE 3B: Backtracking solver
    ├── vision/
    │   └── VisionProvider.kt       ← MODULE 2: Node scanner + OpenCV stub
    ├── gesture/
    │   └── GestureDispatcher.kt    ← MODULE 4: Swipe engine
    ├── service/
    │   ├── FloatingPanelService.kt ← MODULE 1: Overlay UI + ROI editor
    │   └── WordConnectAccessibilityService.kt ← Orchestrator
    └── ui/
        └── MainActivity.kt         ← Permission setup screen
```

---

## Setup Checklist

### 1. Dictionary File
Place a plain-text word list at:
```
app/src/main/res/raw/dictionary.txt
```
**Format:** one lowercase word per line.  
**Recommended:** SOWPODS (~267k words) or TWL06 (~180k words).  
Both are freely available via GitHub (e.g. `dwyl/english-words`).

### 2. Install on Device
```bash
./gradlew installDebug
```

### 3. Grant Permissions (in order)
1. Open **FlowBot** → tap **Grant Overlay Permission** → Allow.
2. Tap **Open Accessibility Settings** → find **FlowBot** → Enable.
3. Tap **Launch Floating Panel** → app moves to background.

### 4. Define Regions
1. Open Word Connect game.
2. Tap **DEFINE ROI** on the floating panel.
3. **Blue overlay (Region 1):** Drag to cover the blank tile grid.
4. **Green overlay (Region 2):** Drag to cover the letter wheel.
5. Tap **SAVE ROI** — positions are persisted to SharedPreferences.

### 5. Start Bot
Tap **START** on the panel. The bot will:
- Scan the screen for letters and blank slots
- Solve words using the Trie dictionary
- Swipe the letter wheel to submit each word

---

## Module Details

### Module 1 — Floating Panel (FloatingPanelService)
- Uses `WindowManager` + `TYPE_APPLICATION_OVERLAY`
- Runs as a `ForegroundService` (required on Android 8+)
- Two draggable ROI overlay rectangles
- Communicates bot on/off state via companion object (same process)

### Module 2 — Vision (VisionProvider)
**Tier 1 — AccessibilityNodeScanner**
- Dumps `AccessibilityNodeInfo` tree from `rootInActiveWindow`
- Filters nodes by ROI coordinates
- Groups grid nodes into rows → `WordSlot`s
- Extracts single-char text nodes from wheel → `LetterTile`s

**Tier 2 — OpenCvVisionProvider (placeholder)**
- Activated automatically when Tier 1 returns null
- Full implementation notes in the class Javadoc
- Requires `org.opencv:opencv-android:4.8.0` dependency

### Module 3 — Dictionary Engine
**Trie** (`engine/Trie.kt`)
- 26-child fixed array per node: O(1) child lookup
- `hasPrefix()` enables early backtracking pruning
- `seal()` marks build-complete; safe to query concurrently after that

**DictionaryEngine** (`engine/DictionaryEngine.kt`)
- `loadDictionary()`: reads `res/raw/dictionary.txt` on `Dispatchers.IO`
- `solve(board)`: matches each `WordSlot` length via backtracking
- `findAllWords()`: bonus — finds ALL valid words of a given length

### Module 4 — Gesture Dispatcher
- Builds a single polyline `Path` through all tile centres
- One `StrokeDescription` = one continuous swipe (no finger lift mid-word)
- Duration scales with pixel path length (natural speed)
- `±4px` jitter on waypoints (configurable via `jitterPx`)
- `300–800ms` random inter-word delay (configurable)

---

## Anti-Detection Notes

| Measure | Where | Default |
|---|---|---|
| Waypoint jitter | `GestureDispatcher.jitterPx` | ±4 px |
| Swipe speed variation | `swipeSpeedPxPerMs` | 0.8 px/ms |
| Inter-word delay | `interWordDelay{Min,Max}Ms` | 300–800 ms |
| Stroke duration range | `min/maxStrokeDurationMs` | 200–1200 ms |

Increase jitter and delay ranges if the target game employs more aggressive bot detection.

---

## OpenCV Integration (When Needed)

Uncomment the dependency in `build.gradle`:
```gradle
implementation 'org.opencv:opencv-android:4.8.0'
```

Implement `OpenCvVisionProvider.extractBoard()` following the step-by-step
guide in its Javadoc:
1. Capture screenshot via `MediaProjection`
2. Crop to each ROI → `Mat`
3. `matchTemplate` against `assets/templates/A.png` … `Z.png`
4. Detect blank slots via `findContours`
5. Return `BoardState`

---

## Extending to Other Games

1. Change `targetPackage` in `WordConnectAccessibilityService` to the new game's package.
2. Adjust the ROI definitions via the panel.
3. If the new game has different word-length mechanics, modify `buildWordSlots()` in `AccessibilityNodeScanner`.
4. For games with letter reuse (tiles can be used in multiple words), remove the tile-removal block in `DictionaryEngine.solve()`.
