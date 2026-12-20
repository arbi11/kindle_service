package com.arbi11.quib27;

import org.json.JSONObject;
import java.util.*;

/** Two independent text tasks. Audio uses its own transcription endpoint. */
record AssistantSettings(Choice suggestions, Choice discussion) {
    private record Model(String id, String label, String instant) {}
    private static final Model DEFAULT_MODEL=new Model("gpt-6.2-sol", "GPT-6.2 Sol", "low");
    private static final List<Model> MODELS=List.of(
        new Model("gpt-6.3-astra", "GPT-6.3 Astra", "low"),
        DEFAULT_MODEL,
        new Model("gpt-6.1-terra", "GPT-6.1 Terra", "none"),
        new Model("gpt-6-luna", "GPT-6 Luna", "none")
    );
    private static final Set<String> PRESETS=Set.of("instant","medium","high","max");

    private static Model find(String id) {
        for(Model model:MODELS)if(model.id.equals(id))return model;
        return null;
    }

    record Choice(String model, String preset) {
        String effort() {
            return "instant".equals(preset) ? find(model).instant : preset;
        }
        JSONObject testRequest() {
            return J.obj("model",model,"input","Reply with Ready.","store",false,
                "reasoning",J.obj("effort",effort()),"max_output_tokens",1000);
        }
        private Choice change(String id,String value) {
            // Older versions accepted free text. Keep the saved selection usable
            // without allowing a new, unrecognized model or arbitrary effort.
            if(model.equals(id)&&preset.equals(value))return this;
            if(find(id)==null||!PRESETS.contains(value))
                throw new IllegalArgumentException("Choose a listed model and reasoning effort.");
            return new Choice(id,value);
        }
    }

    private static Choice saved(String id,String preset) {
        Model model=find(id);
        // Before the dropdowns every model used low. Do not silently turn it
        // off for someone who already entered a Terra or Luna ID.
        if(model==null)return new Choice(id,"low");
        if(preset!=null&&PRESETS.contains(preset))return new Choice(id,preset);
        return new Choice(id,"low".equals(model.instant)?"instant":"low");
    }

    static AssistantSettings from(Map<String,String> settings) {
        String model=settings.getOrDefault("model",DEFAULT_MODEL.id);
        return new AssistantSettings(
            saved(settings.getOrDefault("suggestions_model",model),settings.get("suggestions_effort")),
            saved(model,settings.get("discussion_effort")));
    }

    Map<String,String> stored() {
        return Map.of("model",discussion.model,"discussion_effort",discussion.preset,
            "suggestions_model",suggestions.model,"suggestions_effort",suggestions.preset);
    }

    AssistantSettings change(JSONObject values) {
        return new AssistantSettings(
            suggestions.change(J.text(values,"suggestions_model",100,true),J.text(values,"suggestions_effort",16,true)),
            discussion.change(J.text(values,"discussion_model",100,true),J.text(values,"discussion_effort",16,true)));
    }

    JSONObject view() {
        List<JSONObject> models=new ArrayList<>();
        for(Model m:MODELS)models.add(J.obj("id",m.id,"label",m.label,"instant",m.instant));
        return J.obj("models",J.array(models),
            "suggestions_model",suggestions.model,"suggestions_effort",suggestions.preset,
            "discussion_model",discussion.model,"discussion_effort",discussion.preset);
    }
}
