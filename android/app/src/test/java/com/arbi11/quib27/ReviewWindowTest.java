package com.arbi11.quib27;

import java.util.*;
import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.*;

public class ReviewWindowTest {
    private static JSONObject clip(double start,double end,String words){
        return J.obj("start",start,"end",end,"text",words,"transcribed",1);
    }
    @Test public void shortQuestionFlushDoesNotStallReview(){
        JSONObject first=clip(60,75,"The first part"),shorter=clip(75,80,"then a question"),next=clip(80,95,"a decision");
        assertNull(ReviewWindow.next(List.of(first,shorter),true));
        ReviewWindow batch=ReviewWindow.next(List.of(first,shorter,next,clip(95,110,"later")),true);
        assertSame(next,batch.last());
        assertFalse(batch.silent());
    }
    @Test public void clipsCannotFallOutsideTheSixSegmentContext(){
        List<JSONObject> clips=new ArrayList<>();
        for(int i=0;i<10;i++)clips.add(clip(i,i+1,"speech"));
        assertSame(clips.get(5),ReviewWindow.next(clips,true).last());
        assertNull(ReviewWindow.next(clips.subList(6,10),true));
        assertSame(clips.get(9),ReviewWindow.next(clips.subList(6,10),false).last());
    }
    @Test public void cadenceFollowsSpeechBoundaries(){
        JSONObject question=clip(0,15,"Can we ship?");
        assertSame(question,ReviewWindow.next(List.of(question),true).last());
        JSONObject shortSpeech=clip(0,.5,"Yes"),silence=clip(.5,15.5,"    ");
        assertNull(ReviewWindow.next(List.of(shortSpeech),true));
        ReviewWindow pause=ReviewWindow.next(List.of(shortSpeech,silence),true);
        assertSame(shortSpeech,pause.last());
        assertFalse(pause.silent());
        assertTrue(ReviewWindow.next(List.of(silence),true).silent());
        assertTrue(ReviewWindow.next(List.of(silence),false).silent());
        ReviewWindow lead=ReviewWindow.next(List.of(silence,clip(15.5,20,"hello")),true);
        assertTrue(lead.silent());
        assertSame(silence,lead.last());
    }
    @Test public void includesAnAnswerAlreadyAvailableAtTheBoundary(){
        JSONObject question=clip(0,15,"Which day?"),answer=clip(15,30,"Thursday at six.");
        assertSame(answer,ReviewWindow.next(List.of(question,answer),true).last());
        assertSame(answer,ReviewWindow.next(List.of(question,answer),false).last());
        assertSame(question,ReviewWindow.next(List.of(question,clip(15,30,"")),true).last());
        J.put(answer,"transcribed",0);
        assertSame(question,ReviewWindow.next(List.of(question,answer),true).last());
    }
    @Test public void noReviewCrossesAnUntranscribedClip(){
        JSONObject pending=clip(15,30,"");
        J.put(pending,"transcribed",0);
        assertNull(ReviewWindow.next(List.of(pending,clip(30,45,"late")),false));
        JSONObject speech=clip(0,15,"first");
        assertNull(ReviewWindow.next(List.of(speech,pending),true));
        assertSame(speech,ReviewWindow.next(List.of(speech,pending),false).last());
        assertNull(ReviewWindow.next(List.of(),false));
    }
    @Test public void ordinaryPairImportAndFinalTailAreProcessed(){
        JSONObject first=clip(0,15,"first"),second=clip(15,30,"second"),tail=clip(30,30.5,"end");
        assertSame(second,ReviewWindow.next(List.of(first,second,tail),true).last());
        assertSame(tail,ReviewWindow.next(List.of(tail),false).last());
        assertFalse(ReviewWindow.next(List.of(clip(0,90,"import")),false).silent());
    }
}
