package com.arbi11.quib27;

import java.util.*;
import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.*;

public class AssistantSettingsTest {
    @Test public void perMeetingAssistantAndDriveChoicesDefaultOnIndependently(){
        assertEquals(new Store.MeetingOptions(true,true),Store.MeetingOptions.read(J.obj()));
        assertEquals(new Store.MeetingOptions(true,false),Store.MeetingOptions.read(J.obj("assistant_enabled",false)));
        assertEquals(new Store.MeetingOptions(false,true),Store.MeetingOptions.read(J.obj("drive_sync",false)));
        assertEquals(new Store.MeetingOptions(false,false),
            Store.MeetingOptions.read(J.obj("assistant_enabled",false,"drive_sync",false)));
        assertThrows(IllegalArgumentException.class,()->Store.MeetingOptions.read(J.obj("assistant_enabled","false")));
    }

    private static final String SOL="gpt-6.2-sol", ASTRA="gpt-6.3-astra", TERRA="gpt-6.1-terra", LUNA="gpt-6-luna";
    private static final AssistantSettings defaults=AssistantSettings.from(Map.of("model",SOL));
    private static JSONObject settings(String first,String a,String second,String b) {
        return J.obj("suggestions_model",first,"suggestions_effort",a,"discussion_model",second,"discussion_effort",b);
    }

    @Test public void existingSolRemainsLowForBothTasks(){
        assertEquals(defaults,AssistantSettings.from(Map.of()));
        assertEquals(defaults.suggestions(),defaults.discussion());
        assertEquals(SOL,defaults.discussion().model());
        assertEquals("instant",defaults.suggestions().preset());
        assertEquals("low",defaults.suggestions().effort());
    }

    @Test public void modelsStayInCapabilityOrderRegardlessOfSelection(){
        for(AssistantSettings selection:List.of(defaults,defaults.change(settings(LUNA,"medium",TERRA,"high")))){
            var models=J.list(selection.view().optJSONArray("models"));
            assertEquals(List.of(ASTRA,SOL,TERRA,LUNA),models.stream().map(m->m.optString("id")).toList());
        }
    }

    @Test public void presetsMatchBothRolesAndResponseProbe()throws Exception{
        for(String model:List.of(ASTRA,SOL,TERRA,LUNA)){
            for(String preset:List.of("instant","medium","high","max")){
                String instant=model.equals(SOL)||model.equals(ASTRA)?"low":"none";
                String expected=preset.equals("instant")?instant:preset;
                AssistantSettings updated=defaults.change(settings(model,preset,model,preset));
                assertEquals(updated,AssistantSettings.from(updated.stored()));
                assertEquals(expected,updated.suggestions().effort());
                assertEquals(expected,updated.discussion().effort());
                JSONObject probe=updated.discussion().testRequest();
                assertEquals(model,probe.getString("model"));
                assertEquals(expected,probe.getJSONObject("reasoning").getString("effort"));
                assertFalse(probe.getBoolean("store"));
                assertFalse(probe.has("context"));
            }
        }
    }

    @Test public void choicesSurviveSaveIndependently(){
        AssistantSettings changed=defaults.change(settings(LUNA,"instant",ASTRA,"max"));
        AssistantSettings reloaded=AssistantSettings.from(changed.stored());
        assertEquals("none",reloaded.suggestions().effort());
        assertEquals(ASTRA,reloaded.discussion().model());
        assertEquals("max",reloaded.discussion().effort());
        assertEquals(LUNA,reloaded.view().optString("suggestions_model"));
        assertEquals("max",reloaded.view().optString("discussion_effort"));
        assertEquals(reloaded,reloaded.change(reloaded.view()));
    }

    @Test public void existingCustomOrLowPreservedUntilUserSwitches(){
        for(String id:List.of("gpt-custom-1",TERRA,LUNA)){
            AssistantSettings saved=AssistantSettings.from(Map.of("model",id));
            assertEquals(id,saved.suggestions().model());
            assertEquals("low",saved.suggestions().effort());
            assertEquals("low",saved.discussion().effort());
            AssistantSettings changed=saved.change(settings(id,"low",ASTRA,"high"));
            assertEquals(changed,AssistantSettings.from(changed.stored()));
            assertEquals(saved.suggestions(),changed.suggestions());
            assertEquals("none",changed.change(settings(TERRA,"instant",ASTRA,"high")).suggestions().effort());
        }
    }

    @Test public void rejectsUnknownIdsPartialInputsAndUnsupportedEffort(){
        for(JSONObject input:List.of(new JSONObject(),settings(SOL,"high","gpt-custom-1","high"),
            settings(ASTRA,"none",SOL,"high"),settings(TERRA,"invalid",LUNA,"max"),
            settings("gpt-transcribe","max",LUNA,"high"),settings(SOL,"instant",SOL,"xhigh"))){
            assertThrows(IllegalArgumentException.class,()->defaults.change(input));
        }
    }
}
