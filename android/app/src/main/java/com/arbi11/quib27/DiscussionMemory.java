package com.arbi11.quib27;

import org.json.*;
import java.util.*;
import java.util.regex.*;

/** Select evidence for one question. Only the store supplies eligible evidence.
 * History and suggestion IDs are ranking hints, never a way to load extra rows. */
final class DiscussionMemory {
    private static final int MAX_CONTEXT=78_000, MAX_EVIDENCE=26;
    private static final Pattern WORD=Pattern.compile("\\p{N}+(?:[.,]\\p{N}+)*|[\\p{L}_][\\p{L}\\p{N}_]+");
    private static final Pattern LATEST=Pattern.compile("\\b((last|most recent|latest) (point|thing|part|minute|few|topic|speech)|just (said|say|happened)|ask next)\\b");
    private static final Set<String> FILLER=Set.of(("an am and any are as at be been but by can check could did do does explain for from give go " +
        "had has have he help here how if in into is it its know let me more my of on online or our please " +
        "said say she should so some tell that the their them then there these they this those to us " +
        "was we were what when where which who why will with would you your about again buddy meeting " +
        "now also just next verify elaborate clarify further details detail mean means exactly").split(" "));

    static Set<String> terms(String text){
        Set<String> words=new LinkedHashSet<>();
        Matcher matches=WORD.matcher(text.toLowerCase(Locale.ROOT));
        while(matches.find())if(!FILLER.contains(matches.group()))words.add(matches.group());
        return words;
    }

    private record Turn(JSONObject view,Set<String> ids) {}
    private final List<Turn> turns=new ArrayList<>();
    private final Set<String> direct,subject,related=new LinkedHashSet<>(),pinned=new LinkedHashSet<>(),revisit=new LinkedHashSet<>();
    private final List<JSONObject> recent;
    private final JSONObject discussion;
    private final AttachmentRanking files;
    private final String kind,topic;

    /** History arrives newest first. Recent speech is in recording order. */
    DiscussionMemory(JSONObject request,List<JSONObject> history,List<JSONObject> recent){
        this.recent=recent;
        discussion=MeetingNotes.discussion(request);
        String question=request.optString("question");
        direct=terms(question);
        subject=discussion==null?new LinkedHashSet<>():terms(discussion.optString("title")+" "+discussion.optString("text"));
        if(discussion!=null)addReferences(pinned,discussion.optJSONArray("citation_ids"));
        boolean latest=discussion==null&&LATEST.matcher(question.toLowerCase(Locale.ROOT)).find();
        JSONObject previous=null;
        boolean continuing=direct.isEmpty();
        for(JSONObject row:history){
            JSONObject snapshot=MeetingNotes.discussion(row);
            String title=snapshot==null?"":snapshot.optString("title");
            Set<String> ids=new LinkedHashSet<>();
            if(snapshot!=null)addReferences(ids,snapshot.optJSONArray("citation_ids"));
            try{
                for(JSONObject citation:J.list(new JSONArray(row.optString("citations","[]")))){
                    // Older web answers stored public link objects in this same column.
                    if(!citation.has("url")&&citation.has("quote"))ids.add(citation.optString("id"));
                }
            }catch(JSONException ignored){ /* Malformed legacy references cannot supply evidence. */ }
            Set<String> words=terms(title+" "+row.optString("question")+" "+row.optString("answer"));
            boolean same=discussion!=null&&row.optInt("same_discussion")==1;
            boolean matches;
            if(discussion!=null){
                // Don't link different pinned topics just because both mention an app or a test.
                matches=same||discussion.optString("title").equals(title)||!Collections.disjoint(pinned,ids)
                    ||(title.isEmpty()&&!Collections.disjoint(subject,words));
            }else{
                matches=!latest&&(continuing||!Collections.disjoint(direct,words)||!Collections.disjoint(revisit,ids));
                // A short sequence such as "why?" then "check online" can have
                // no citations of its own. Carry it back to the substantive turn.
                continuing=continuing&&title.isEmpty()&&terms(row.optString("question")).isEmpty();
            }
            JSONObject view=J.obj("question",row.optString("question"),"answer",row.optString("answer"),
                "web_search",row.optInt("web_search"),"related",matches,"untrusted",true);
            if(!title.isEmpty()){
                J.put(view,"discussion_title",title);
                J.put(view,"same_discussion",same);
            }
            if(matches){
                if(previous==null||direct.isEmpty()&&terms(previous.optString("question")).isEmpty())previous=view;
                revisit.addAll(ids);
                related.addAll(words);
            }
            turns.add(new Turn(view,ids));
        }
        Collections.reverse(turns);
        if(discussion!=null){kind="discussion";topic=discussion.optString("title");}
        else if(previous!=null){kind="follow_up";topic=previous.optString("question");}
        else if(latest||direct.isEmpty()){
            kind="latest_speech";topic="Most recent transcribed speech";
            if(!recent.isEmpty())subject.addAll(terms(recent.get(recent.size()-1).optString("text")));
        }else{kind="question";topic=question;}
        files=new AttachmentRanking(question,subject,related);
    }

    private static void addReferences(Set<String> ids,JSONArray input){
        if(input!=null)for(int i=0;i<input.length();i++)ids.add(input.optString(i));
    }

    Set<String> query(){
        Set<String> words=new HashSet<>(direct);
        words.addAll(subject);
        words.addAll(related);
        return words;
    }

    private static class Hit {
        final JSONObject row;
        final int score;
        JSONObject before,after;
        Hit(JSONObject row,int score){this.row=row;this.score=score;}
    }
    private final Map<String,Hit> cited=new HashMap<>();
    private final List<Hit> speech=new ArrayList<>(),background=new ArrayList<>();
    private Hit last;

    static int score(Set<String> words,Set<String> direct,Set<String> subject,Set<String> related){
        int ask=0,pin=0,prior=0;
        for(String word:words){
            if(direct.contains(word))ask++;
            if(subject.contains(word))pin++;
            if(related.contains(word))prior++;
        }
        // An explicit new subject (e.g. iPhone within an Android discussion)
        // outranks any number of incidental hits on the pinned title or history.
        return ask*32+Math.min(3,pin)*8+Math.min(6,prior);
    }

    /** Feed current speech in ordinal order. Retain only bounded top hits, pinned
     * evidence and their nearest transcribed neighbors, even on long imports. */
    void consider(JSONObject row,boolean here){
        String id=row.optString("id");
        if(row.optString("text").isBlank())return;
        if(!here&&row.has("source_scope")){
            if(pinned.contains(id)||revisit.contains(id))cited.put(id,new Hit(row,0));
            files.consider(row);
            return;
        }
        int score=score(terms(row.optString("text")),direct,subject,related);
        Hit hit=new Hit(row,score);
        if(here){
            if(last!=null){last.after=row;hit.before=last.row;}
            last=hit;
        }
        if(pinned.contains(id)||revisit.contains(id))cited.put(id,hit);
        if(score==0)return;
        List<Hit> ranked=here?speech:background;
        int i=0;
        while(i<ranked.size()&&ranked.get(i).score>=score)i++;
        if(i<12){ranked.add(i,hit);if(ranked.size()>12)ranked.remove(12);}
    }

    private static void add(Map<String,JSONObject> selected,JSONObject row){
        if(row!=null&&selected.size()<MAX_EVIDENCE)selected.putIfAbsent(row.optString("id"),row);
    }
    private static JSONArray available(Set<String> ids,Map<String,JSONObject> selected){
        JSONArray result=new JSONArray();
        for(String id:ids)if(selected.containsKey(id))result.put(id);
        return result;
    }

    void finish(JSONObject context){
        MeetingNotes.markLatestSpeech(context,recent);
        if(discussion!=null)J.put(context,"discussion",discussion);
        Map<String,JSONObject> selected=new LinkedHashMap<>();
        List<Hit> anchors=new ArrayList<>();
        for(String id:pinned)if(cited.containsKey(id))anchors.add(cited.get(id));
        for(Hit hit:anchors)add(selected,hit.row);
        List<JSONObject> passages=files.selected();
        // Honor a selected Discuss topic first, even on an explicit file request.
        if(files.requested())for(int i=0;i<Math.min(2,passages.size());i++)add(selected,passages.get(i));
        anchors.addAll(speech.subList(0,Math.min(3,speech.size())));
        int count=0;
        for(String id:revisit){
            Hit hit=cited.get(id);
            if(hit!=null&&!anchors.contains(hit)){anchors.add(hit);if(++count==5)break;}
        }
        for(Hit hit:anchors)add(selected,hit.row);
        if(!files.requested())for(int i=0;i<Math.min(2,passages.size());i++)add(selected,passages.get(i));
        for(int i=0;i<Math.min(2,background.size());i++)add(selected,background.get(i).row);
        Set<String> focus=new LinkedHashSet<>(selected.keySet());
        String latest=context.optString("current_segment_id");
        if(!recent.isEmpty())add(selected,recent.get(recent.size()-1));
        if(kind.equals("latest_speech")){focus.clear();if(!latest.isEmpty())focus.add(latest);}
        for(Hit hit:anchors){add(selected,hit.before);add(selected,hit.after);}
        Set<String> core=new HashSet<>(selected.keySet());
        for(int i=recent.size()-1;i>=0;i--)add(selected,recent.get(i));
        for(JSONObject passage:passages)add(selected,passage);
        for(Hit hit:speech)add(selected,hit.row);
        for(Hit hit:background)add(selected,hit.row);

        // Leave space for the discussion's separate web result and validation feedback.
        // Trim low-priority material first. Never leave a dangling citation in history.
        while(true){
            J.put(context,"primary_focus",J.obj("kind",kind,"topic",topic,"evidence_ids",available(focus,selected),"untrusted",true));
            JSONArray history=new JSONArray();
            for(Turn turn:turns){
                J.put(turn.view,"citation_ids",available(turn.ids,selected));
                history.put(turn.view);
            }
            J.put(context,"chat_history",history);
            J.put(context,"evidence",J.array(selected.values()));
            if(context.toString().length()<=MAX_CONTEXT)return;
            String drop=null;
            for(String id:selected.keySet())if(!core.contains(id))drop=id;
            if(drop!=null){selected.remove(drop);continue;}
            JSONArray cards=context.optJSONArray("cards");
            if(cards!=null&&cards.length()>0){cards.remove(cards.length()-1);continue;}
            if(turns.size()>1){
                int discard=0;
                for(int i=0;i<turns.size();i++)if(!turns.get(i).view.optBoolean("related")){discard=i;break;}
                turns.remove(discard);
                continue;
            }
            // Prefer dropping unpinned project documents to losing the neighboring
            // clips that can complete a sentence across a recording boundary.
            for(String id:selected.keySet())if(!pinned.contains(id)&&!id.equals(latest)&&
                (drop==null||selected.get(id).has("source_group")||!selected.get(drop).has("source_group")))drop=id;
            if(drop!=null){selected.remove(drop);continue;}
            if(!turns.isEmpty()){turns.clear();continue;}
            throw new IllegalArgumentException("The selected context is too large. Shorten the project brief.");
        }
    }
}
