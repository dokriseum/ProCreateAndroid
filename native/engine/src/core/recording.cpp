#include "atelier/recording.h"

#include <algorithm>

namespace atelier {

namespace {

Json colorToJson(const rhi::Color& c) { return Json(Json::Array{c.r, c.g, c.b, c.a}); }

rhi::Color colorFromJson(const Json& json, rhi::Color fallback) {
    const Json::Array& a = json.array();
    if (a.size() != 4) return fallback;
    return {static_cast<float>(a[0].number()), static_cast<float>(a[1].number()), static_cast<float>(a[2].number()),
            static_cast<float>(a[3].number())};
}

Json taperToJson(const TaperParams& t) {
    return Json(Json::Object{
        {"start", t.start}, {"end", t.end}, {"size", t.size}, {"opacity", t.opacity}, {"tip", t.tip}});
}

TaperParams taperFromJson(const Json& json) {
    TaperParams t;
    const auto f = [&json](const char* key, float fallback) { return static_cast<float>(json.get(key, fallback)); };
    t.start = f("start", t.start);
    t.end = f("end", t.end);
    t.size = f("size", t.size);
    t.opacity = f("opacity", t.opacity);
    t.tip = f("tip", t.tip);
    return t;
}

// Ein Sample als Liste: Zeit (ns), x, y, Druck, Neigung, Azimut, Zeiger, Werkzeug, Phase, Flags und – nur wenn
// gemeldet – die Drehung um die Stiftachse.
Json sampleToJson(const InputSample& s) {
    Json::Array a{s.timestampNanos, s.x, s.y, s.pressure, s.tilt, s.orientation, s.pointerId,
                  static_cast<int32_t>(s.tool), static_cast<int32_t>(s.phase), s.flags};
    if (s.barrelRoll != 0.0f) a.emplace_back(s.barrelRoll);
    return Json(std::move(a));
}

Json modulationToJson(const Modulation& m) {
    Json::Object o{{"pressure", m.pressure}, {"tilt", m.tilt}, {"tiltAngle", m.tiltAngle}, {"roll", m.roll}};
    if (m.pressureCurve.count >= 2) {
        Json::Array points;
        for (int32_t i = 0; i < m.pressureCurve.count * 2; ++i) points.emplace_back(m.pressureCurve.xy[static_cast<size_t>(i)]);
        o["pressureCurve"] = Json(std::move(points));
    }
    return Json(std::move(o));
}

Modulation modulationFromJson(const Json& json, Modulation m) {
    const auto f = [&json](const char* key, float fallback) { return static_cast<float>(json.get(key, fallback)); };
    m.pressure = f("pressure", m.pressure);
    m.tilt = f("tilt", m.tilt);
    m.tiltAngle = f("tiltAngle", m.tiltAngle);
    m.roll = f("roll", m.roll);
    m.pressureCurve = {};
    if (json["pressureCurve"].isArray()) {
        const Json::Array& a = json["pressureCurve"].array();
        std::vector<float> points;
        for (const Json& v : a) points.push_back(static_cast<float>(v.number()));
        if (points.size() % 2 == 0) m.pressureCurve = Curve::of(points.data(), static_cast<int32_t>(points.size() / 2));
    }
    return m;
}

bool sampleFromJson(const Json& json, InputSample& s) {
    const Json::Array& a = json.array();
    if (a.size() != 10 && a.size() != 11) return false;
    s.timestampNanos = static_cast<int64_t>(a[0].number());
    s.x = static_cast<float>(a[1].number());
    s.y = static_cast<float>(a[2].number());
    s.pressure = static_cast<float>(a[3].number());
    s.tilt = static_cast<float>(a[4].number());
    s.orientation = static_cast<float>(a[5].number());
    s.pointerId = static_cast<int32_t>(a[6].number());
    s.tool = static_cast<ToolType>(static_cast<int32_t>(a[7].number()));
    s.phase = static_cast<InputPhase>(static_cast<int32_t>(a[8].number()));
    s.flags = static_cast<int32_t>(a[9].number());
    s.barrelRoll = a.size() > 10 ? static_cast<float>(a[10].number()) : 0.0f;
    return true;
}

Json sizeToJson(SurfaceSize s) { return Json(Json::Array{s.width, s.height}); }

SurfaceSize sizeFromJson(const Json& json) {
    const Json::Array& a = json.array();
    if (a.size() != 2) return {};
    return {static_cast<int32_t>(a[0].number()), static_cast<int32_t>(a[1].number())};
}

}  // namespace

Json brushToJson(const BrushParams& b) {
    Json json(Json::Object{
        {"maxDiameter", b.maxDiameter},
        {"spacing", b.spacing},
        {"hardness", b.hardness},
        {"flow", b.flow},
        {"opacity", b.opacity},
        {"color", colorToJson(b.color)},
        {"renderMode", static_cast<int32_t>(b.renderMode)},
        {"tool", static_cast<int32_t>(b.tool)},
        {"streamLine", b.smoothing.streamLine},
        {"streamLinePressure", b.smoothing.streamLinePressure},
        {"stabilization", b.smoothing.stabilization},
        {"motionFilter", b.smoothing.motionFilter},
        {"motionExpression", b.smoothing.motionExpression},
        {"pressureTaper", taperToJson(b.pressureTaper)},
        {"touchTaper", taperToJson(b.touchTaper)},
        {"spacingJitter", b.spacingJitter},
        {"jitterLateral", b.jitterLateral},
        {"jitterLinear", b.jitterLinear},
        {"fallOff", b.fallOff},
        {"shape", b.shape},
        {"invertShape", b.invertShape},
        {"shapeInput", static_cast<int32_t>(b.shapeInput)},
        {"rotation", b.rotation},
        {"scatter", b.scatter},
        {"count", b.count},
        {"countJitter", b.countJitter},
        {"randomized", b.randomized},
        {"flipX", b.flipX},
        {"flipY", b.flipY},
        {"roundness", b.roundness},
        {"grain", b.grain},
        {"grainMode", static_cast<int32_t>(b.grainMode)},
        {"grainScale", b.grainScale},
        {"grainMovement", b.grainMovement},
        {"grainRotation", b.grainRotation},
        {"grainDepth", b.grainDepth},
        {"grainDepthMin", b.grainDepthMin},
        {"grainDepthJitter", b.grainDepthJitter},
        {"grainOffsetJitter", b.grainOffsetJitter},
    });
    // Kopplungen (Spec 03 §3.0): nur die, die vom Standard abweichen.
    Json::Object dynamics;
    const PenDynamics defaults;
    for (int32_t i = 0; i < PenDynamics::kCount; ++i) {
        if (!(b.dynamics.at(i) == defaults.at(i))) dynamics[PenDynamics::name(i)] = modulationToJson(b.dynamics.at(i));
    }
    if (!dynamics.empty()) json.object()["dynamics"] = Json(std::move(dynamics));
    // Farbdynamik, Dynamik und Nassmischung (§3.7–3.9) als flache Reihen, nur wenn nicht Standard.
    const auto group = [&json](const char* key, const float* values, int32_t count) {
        Json::Array a;
        for (int32_t k = 0; k < count; ++k) a.emplace_back(values[k]);
        json.object()[key] = Json(std::move(a));
    };
    const BrushParams standard;
    if (!(b.colorDynamics == standard.colorDynamics)) {
        float v[kColorDynamicsFloats];
        pack(b.colorDynamics, v);
        group("colorDynamics", v, kColorDynamicsFloats);
        json.object()["secondaryColor"] = colorToJson(b.secondaryColor);
    }
    if (!(b.speed == standard.speed)) {
        float v[kSpeedDynamicsFloats];
        pack(b.speed, v);
        group("speedDynamics", v, kSpeedDynamicsFloats);
    }
    if (!(b.wetMix == standard.wetMix)) {
        float v[kWetMixFloats];
        pack(b.wetMix, v);
        group("wetMix", v, kWetMixFloats);
    }
    if (!b.paper) json.object()["paper"] = false;
    if (b.lasso != standard.lasso) json.object()["lasso"] = static_cast<int32_t>(b.lasso);
    if (b.secondary) {
        json.object()["secondary"] = brushToJson(*b.secondary);
        json.object()["combineMode"] = static_cast<int32_t>(b.combineMode);
    }
    return json;
}

BrushParams brushFromJson(const Json& json) {
    BrushParams b;
    const auto f = [&json](const char* key, float fallback) { return static_cast<float>(json.get(key, fallback)); };
    const auto i = [&json](const char* key, int32_t fallback) {
        return static_cast<int32_t>(json.get(key, static_cast<double>(fallback)));
    };
    b.maxDiameter = f("maxDiameter", b.maxDiameter);
    // Ältere Aufzeichnungen (vor M1-BR-07) beschreiben die Größenspanne als minDiameterRatio.
    if (json.has("minDiameterRatio")) b.setMinDiameterRatio(f("minDiameterRatio", 0.15f));
    const Json& dynamics = json["dynamics"];
    for (int32_t k = 0; k < PenDynamics::kCount; ++k) {
        if (dynamics.has(PenDynamics::name(k))) {
            b.dynamics.at(k) = modulationFromJson(dynamics[PenDynamics::name(k)], b.dynamics.at(k));
        }
    }
    b.spacing = f("spacing", b.spacing);
    b.hardness = f("hardness", b.hardness);
    b.flow = f("flow", b.flow);
    b.opacity = f("opacity", b.opacity);
    b.color = colorFromJson(json["color"], b.color);
    b.renderMode = static_cast<RenderMode>(
        std::clamp(i("renderMode", static_cast<int32_t>(b.renderMode)), 0, static_cast<int32_t>(RenderMode::IntenseBlending)));
    b.tool = static_cast<BrushTool>(std::clamp(i("tool", 0), 0, static_cast<int32_t>(BrushTool::Erase)));
    b.smoothing.streamLine = f("streamLine", b.smoothing.streamLine);
    b.smoothing.streamLinePressure = f("streamLinePressure", b.smoothing.streamLinePressure);
    b.smoothing.stabilization = f("stabilization", b.smoothing.stabilization);
    b.smoothing.motionFilter = f("motionFilter", b.smoothing.motionFilter);
    b.smoothing.motionExpression = f("motionExpression", b.smoothing.motionExpression);
    if (json.has("pressureTaper")) b.pressureTaper = taperFromJson(json["pressureTaper"]);
    if (json.has("touchTaper")) b.touchTaper = taperFromJson(json["touchTaper"]);
    b.spacingJitter = f("spacingJitter", b.spacingJitter);
    b.jitterLateral = f("jitterLateral", b.jitterLateral);
    b.jitterLinear = f("jitterLinear", b.jitterLinear);
    b.fallOff = f("fallOff", b.fallOff);
    const auto group = [&json](const char* key, float* values, int32_t count) {
        if (!json[key].isArray() || json[key].array().size() != static_cast<size_t>(count)) return false;
        for (int32_t k = 0; k < count; ++k) values[k] = static_cast<float>(json[key].array()[static_cast<size_t>(k)].number());
        return true;
    };
    float colorValues[kColorDynamicsFloats];
    if (group("colorDynamics", colorValues, kColorDynamicsFloats)) unpack(colorValues, b.colorDynamics);
    b.secondaryColor = colorFromJson(json["secondaryColor"], b.secondaryColor);
    float speedValues[kSpeedDynamicsFloats];
    if (group("speedDynamics", speedValues, kSpeedDynamicsFloats)) unpack(speedValues, b.speed);
    float wetValues[kWetMixFloats];
    if (group("wetMix", wetValues, kWetMixFloats)) unpack(wetValues, b.wetMix);
    if (json["secondary"].isObject()) {
        b.secondary = std::make_shared<const BrushParams>(brushFromJson(json["secondary"]));
        b.combineMode = static_cast<BlendMode>(
            std::clamp(i("combineMode", 0), 0, static_cast<int32_t>(BlendMode::Luminosity)));
    }
    b.lasso = static_cast<LassoMode>(std::clamp(i("lasso", 0), 0, static_cast<int32_t>(LassoMode::Outline)));
    b.paper = json["paper"].boolean(b.paper);
    b.shape = i("shape", b.shape);
    b.invertShape = json["invertShape"].boolean(b.invertShape);
    b.shapeInput = static_cast<ShapeInput>(i("shapeInput", static_cast<int32_t>(b.shapeInput)));
    b.rotation = f("rotation", b.rotation);
    b.scatter = f("scatter", b.scatter);
    b.count = i("count", b.count);
    b.countJitter = f("countJitter", b.countJitter);
    b.randomized = json["randomized"].boolean(b.randomized);
    b.flipX = json["flipX"].boolean(b.flipX);
    b.flipY = json["flipY"].boolean(b.flipY);
    b.roundness = f("roundness", b.roundness);
    b.grain = i("grain", b.grain);
    b.grainMode = static_cast<GrainMode>(i("grainMode", static_cast<int32_t>(b.grainMode)));
    b.grainScale = f("grainScale", b.grainScale);
    b.grainMovement = f("grainMovement", b.grainMovement);
    b.grainRotation = f("grainRotation", b.grainRotation);
    b.grainDepth = f("grainDepth", b.grainDepth);
    b.grainDepthMin = f("grainDepthMin", b.grainDepthMin);
    b.grainDepthJitter = f("grainDepthJitter", b.grainDepthJitter);
    b.grainOffsetJitter = f("grainOffsetJitter", b.grainOffsetJitter);
    return b;
}

Json Recording::toJson() const {
    Json::Array list;
    for (const RecordedEvent& e : events) {
        switch (e.kind) {
            case RecordedEvent::Kind::Samples: {
                Json::Array data;
                for (const InputSample& s : e.samples) data.push_back(sampleToJson(s));
                list.push_back(Json(Json::Object{
                    {"type", "samples"}, {"surface", sizeToJson(e.surface)}, {"data", Json(std::move(data))}}));
                break;
            }
            case RecordedEvent::Kind::Brush:
                list.push_back(Json(Json::Object{{"type", "brush"}, {"brush", brushToJson(e.brush)}}));
                break;
            case RecordedEvent::Kind::View: {
                Json::Object view{{"type", "view"}};
                if (e.view) {
                    view["scale"] = e.view->scale;
                    view["rotation"] = e.view->rotation;
                    view["originX"] = e.view->originX;
                    view["originY"] = e.view->originY;
                    if (e.view->mirrored) view["mirrored"] = true;
                } else {
                    view["fit"] = true;
                }
                list.push_back(Json(std::move(view)));
                break;
            }
            case RecordedEvent::Kind::Image:
                list.push_back(Json(Json::Object{{"type", "image"},
                                                 {"id", e.imageId},
                                                 {"width", e.image.width},
                                                 {"height", e.image.height},
                                                 {"gray", base64Encode(e.image.gray)}}));
                break;
            case RecordedEvent::Kind::Paper:
                list.push_back(Json(Json::Object{{"type", "paper"},
                                                 {"image", e.paper.image},
                                                 {"scale", e.paper.scale},
                                                 {"strength", e.paper.strength},
                                                 {"tooth", e.paper.tooth},
                                                 {"visibility", e.paper.visibility}}));
                break;
            case RecordedEvent::Kind::Guide: {
                Json::Array vanishing;
                for (const ShapePoint& p : e.guide.vanishing) {
                    vanishing.emplace_back(p.x);
                    vanishing.emplace_back(p.y);
                }
                list.push_back(Json(Json::Object{{"type", "guide"},
                                                 {"kind", static_cast<int32_t>(e.guide.type)},
                                                 {"assist", e.guide.assist},
                                                 {"originX", e.guide.originX},
                                                 {"originY", e.guide.originY},
                                                 {"rotation", e.guide.rotation},
                                                 {"vanishing", Json(std::move(vanishing))},
                                                 {"symmetry", static_cast<int32_t>(e.guide.symmetry)},
                                                 {"rotational", e.guide.rotational},
                                                 {"sectors", e.guide.sectors}}));
                break;
            }
        }
    }
    return Json(Json::Object{
        {"format", kFormat},
        {"version", kVersion},
        {"canvas", sizeToJson(canvas)},
        {"tolerance", tolerance},
        {"description", description},
        {"events", Json(std::move(list))},
    });
}

bool Recording::fromJson(const Json& json, Recording& out, std::string* error) {
    const auto fail = [error](const std::string& reason) {
        if (error) *error = reason;
        return false;
    };
    if (json["format"].string() != kFormat) return fail("kein Atelier-Strich-Aufzeichnungsformat");
    const int32_t version = static_cast<int32_t>(json.get("version", 0));
    if (version < 1 || version > kVersion) return fail("Version " + std::to_string(version) + " nicht unterstützt");
    Recording r;
    r.canvas = sizeFromJson(json["canvas"]);
    if (r.canvas.isEmpty()) return fail("Leinwandgröße fehlt");
    r.tolerance = static_cast<int32_t>(json.get("tolerance", r.tolerance));
    r.description = json["description"].string();
    for (const Json& e : json["events"].array()) {
        RecordedEvent event;
        const std::string& type = e["type"].string();
        if (type == "samples") {
            event.kind = RecordedEvent::Kind::Samples;
            event.surface = sizeFromJson(e["surface"]);
            for (const Json& s : e["data"].array()) {
                InputSample sample;
                if (!sampleFromJson(s, sample)) return fail("Sample mit falscher Länge");
                event.samples.push_back(sample);
            }
        } else if (type == "brush") {
            event.kind = RecordedEvent::Kind::Brush;
            event.brush = brushFromJson(e["brush"]);
        } else if (type == "view") {
            event.kind = RecordedEvent::Kind::View;
            if (!e["fit"].boolean(false)) {
                event.view = ViewTransform{static_cast<float>(e.get("scale", 1.0)), static_cast<float>(e.get("rotation", 0.0)),
                                           static_cast<float>(e.get("originX", 0.0)),
                                           static_cast<float>(e.get("originY", 0.0)), e["mirrored"].boolean(false)};
            }
        } else if (type == "image") {
            event.kind = RecordedEvent::Kind::Image;
            event.imageId = static_cast<int32_t>(e.get("id", 0));
            event.image.width = static_cast<int32_t>(e.get("width", 0));
            event.image.height = static_cast<int32_t>(e.get("height", 0));
            if (!base64Decode(e["gray"].string(), event.image.gray)) return fail("Bilddaten beschädigt");
        } else if (type == "paper") {
            event.kind = RecordedEvent::Kind::Paper;
            event.paper.image = static_cast<int32_t>(e.get("image", 0));
            event.paper.scale = static_cast<float>(e.get("scale", event.paper.scale));
            event.paper.strength = static_cast<float>(e.get("strength", event.paper.strength));
            event.paper.tooth = static_cast<float>(e.get("tooth", event.paper.tooth));
            event.paper.visibility = static_cast<float>(e.get("visibility", event.paper.visibility));
        } else if (type == "guide") {
            event.kind = RecordedEvent::Kind::Guide;
            GuideParams& g = event.guide;
            const auto code = [&e](const char* key, int32_t max) {
                return std::clamp(static_cast<int32_t>(e.get(key, 0)), 0, max);
            };
            g.type = static_cast<GuideType>(code("kind", static_cast<int32_t>(GuideType::Symmetry)));
            g.assist = e["assist"].boolean(false);
            g.originX = static_cast<float>(e.get("originX", 0.0));
            g.originY = static_cast<float>(e.get("originY", 0.0));
            g.rotation = static_cast<float>(e.get("rotation", 0.0));
            const Json::Array& v = e["vanishing"].array();
            for (size_t i = 0; i + 1 < v.size() && g.vanishing.size() < 3; i += 2) {
                g.vanishing.push_back({static_cast<float>(v[i].number()), static_cast<float>(v[i + 1].number())});
            }
            g.symmetry = static_cast<SymmetryMode>(code("symmetry", static_cast<int32_t>(SymmetryMode::Radial)));
            g.rotational = e["rotational"].boolean(false);
            g.sectors = static_cast<int32_t>(e.get("sectors", kDefaultSectors));
        } else {
            continue;  // unbekannte Ereignisse späterer Versionen überspringen
        }
        r.events.push_back(std::move(event));
    }
    out = std::move(r);
    return true;
}

void StrokeRecorder::start(const Renderer& renderer) {
    active_ = true;
    recording_ = Recording{};
    recording_.canvas = renderer.canvasSize();
    for (int32_t id : renderer.brushImageIds()) image(id, *renderer.brushImage(id));
    if (!(renderer.paper() == Paper{})) paper(renderer.paper());
    if (renderer.guide().type != GuideType::None) guide(renderer.guide());
    view(renderer.view());
    brush(renderer.brush());
}

void StrokeRecorder::samples(const InputSample* samples, size_t count, SurfaceSize surface) {
    if (!active_ || count == 0) return;
    auto& events = recording_.events;
    if (events.empty() || events.back().kind != RecordedEvent::Kind::Samples || events.back().surface != surface) {
        RecordedEvent event;
        event.kind = RecordedEvent::Kind::Samples;
        event.surface = surface;
        events.push_back(std::move(event));
    }
    events.back().samples.insert(events.back().samples.end(), samples, samples + count);
}

void StrokeRecorder::brush(const BrushParams& brush) {
    if (!active_) return;
    RecordedEvent event;
    event.kind = RecordedEvent::Kind::Brush;
    event.brush = brush;
    recording_.events.push_back(std::move(event));
}

void StrokeRecorder::view(const std::optional<ViewTransform>& view) {
    if (!active_) return;
    RecordedEvent event;
    event.kind = RecordedEvent::Kind::View;
    event.view = view;
    recording_.events.push_back(std::move(event));
}

void StrokeRecorder::image(int32_t id, const BrushImage& image) {
    if (!active_) return;
    RecordedEvent event;
    event.kind = RecordedEvent::Kind::Image;
    event.imageId = id;
    event.image = image;
    recording_.events.push_back(std::move(event));
}

void StrokeRecorder::paper(const Paper& paper) {
    if (!active_) return;
    RecordedEvent event;
    event.kind = RecordedEvent::Kind::Paper;
    event.paper = paper;
    recording_.events.push_back(std::move(event));
}

void StrokeRecorder::guide(const GuideParams& guide) {
    if (!active_) return;
    RecordedEvent event;
    event.kind = RecordedEvent::Kind::Guide;
    event.guide = guide;
    recording_.events.push_back(std::move(event));
}

Recording StrokeRecorder::stop() {
    active_ = false;
    return std::move(recording_);
}

void replay(const Recording& recording, Renderer& renderer, rhi::Device& device) {
    for (const RecordedEvent& e : recording.events) {
        switch (e.kind) {
            case RecordedEvent::Kind::Samples:
                renderer.applyInput(e.samples.data(), e.samples.size(), e.surface);
                renderer.renderFrame(device, e.surface);
                break;
            case RecordedEvent::Kind::Brush:
                renderer.setBrush(e.brush);
                break;
            case RecordedEvent::Kind::View:
                renderer.setView(e.view ? &*e.view : nullptr);
                break;
            case RecordedEvent::Kind::Image:
                renderer.defineBrushImage(e.imageId, e.image);
                break;
            case RecordedEvent::Kind::Paper:
                renderer.setPaper(e.paper);
                break;
            case RecordedEvent::Kind::Guide:
                renderer.setGuide(e.guide);
                break;
        }
    }
}

}  // namespace atelier
