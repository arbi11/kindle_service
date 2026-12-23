package com.arbi11.quib27;

import org.json.*;
import java.util.*;
import java.util.regex.*;

/** Select evidence for one question. Only the store supplies eligible evidence.
 * History and suggestion IDs are ranking hints, never a way to load extra rows. */
final class DiscussionMemory {
    private static final int MAX_CONTEXT=78_000, MAX_EVIDENCE=26;
    private static final Pattern WORD=Pattern.compile("\\p{N}+(?:[.,]\\p{N}+)*|[\\p{L}_][\\p{L}\\p{N}_]+");
    private static final Pattern LATEST=Pattern.compile("\\b((last|most recent|latest) (point|thing|part|minute|few|topic|speech)|just (said|say|happened))\\b");
    private static final Pattern ASK=Pattern.compile("\\b(follow[\\p{Pd} ]?ups?|ask next|(?:can|should|could|would|might) (?:i|we) ask|(?:ask|good|best|another|suggest|better|insightful) (?:\\w+ )?questions?)\\b");
    private static final Pattern CONTRIBUTE=Pattern.compile("\\b((can|should|could|would|might) (i|we) (say|contribute|add|clarify|challenge)|observations?|what to say)\\b");
    private static final Pattern EXPLAIN=Pattern.compile("\\b(explain|elaborate|what(?:['’]s| is| does) (this|that|it)|does (this|that|it) mean)\\b");
    private static final Pattern DIFFERENT=Pattern.compile("\\b((another|different|new|other|fresh) (angle|approach|perspective|one)|what else)\\b");
    private static final Pattern DEEPER=Pattern.compile("\\b((go|dig|dive) deeper|in (more )?depth|explain (this )?further)\\b");
    private static final Pattern REPHRASE=Pattern.compile("\\b(repeat|rephrase|reword|say (that|it) again)\\b");
    private static final Set<String> ADVICE_WORDS=Set.of(("ask questions question follow ups up followup followups good great best better " +
        "insightful smart useful another make suggest observation observations contribute add clarify challenge assumption assumptions").split(" "));
    private static final Set<String> ADVICE=Set.of("ask","ask_or_observe","observe","say","challenge","clarify");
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

    // These are ranking hints only. Always send the original question unchanged.
    // Keep words such as "question" and "good" searchable in speech and files
    // while preventing a request for advice from retrieving old pleasantries.
    private record Request(String action,Set<String> topics,boolean latest) {}
    private static Request parse(String question){
        String q=question.toLowerCase(Locale.ROOT);
        boolean latest=LATEST.matcher(q).find();
        String action="answer";
        String topic=q.replace("this topic","").replace("this suggestion","")
            .replace("in plain language","").replace("the last point","");
        Set<String> words=terms(topic);
        if(REPHRASE.matcher(q).find()){
            action="rephrase";words.removeAll(List.of("repeat","rephrase","reword"));
        }else if(DIFFERENT.matcher(q).find()){
            action="another_angle";words=terms(DIFFERENT.matcher(topic).replaceAll(""));
        }else if(DEEPER.matcher(q).find()){
            action="go_deeper";words.removeAll(List.of("dive","dig","deeper","depth"));
        }else if(ASK.matcher(q).find()){
            action=q.contains("observation")?"ask_or_observe":"ask";
        }else if(CONTRIBUTE.matcher(q).find()){
            action=q.contains("observation")?"observe":q.contains("challenge")?"challenge":q.contains("clarify")?"clarify":"say";
        }else if(EXPLAIN.matcher(q).find()){
            action="explain";
        }else if(q.contains("affect our project")){
            action="impact";words.removeAll(List.of("affect","project"));
        }
        if(ADVICE.contains(action))words.removeAll(ADVICE_WORDS);
        return new Request(action,words,latest);
    }

    private record Turn(JSONObject view,Set<String> ids) {}
    private final List<Turn> turns=new ArrayList<>();
    private final Set<String> direct,subject,related=new LinkedHashSet<>(),pinned=new LinkedHashSet<>(),revisit=new LinkedHashSet<>();
    private final List<JSONObject> recent;
    private final JSONObject discussion;
    private final AttachmentRanking files;
    private final String kind,topic,action;
    private final String redirected;
    private final boolean subjectChanged;
    AttachmentRanking ranking(){return files;}
    Set<String> references(){
        Set<String> ids=new LinkedHashSet<>(pinned);ids.addAll(revisit);return ids;
    }

    // A correction like “it's in the slides” supplies a location, not a replacement subject.
    // Stay in the same thread. Do not inherit text from an inaccessible history row.
    private static String redirectSubject(String question,JSONObject discussion,List<JSONObject> history,Set<String> terms){
        if(!AttachmentRanking.redirects(question))return "";
        for(JSONObject prior:history){
            if(discussion!=null&&prior.optInt("same_discussion")!=1)continue;
            if(discussion==null&&MeetingNotes.discussion(prior)!=null)continue;
            String text=prior.optString("question");
            if(AttachmentRanking.redirects(text))continue;
            Set<String> words=parse(text).topics();
            if(words.isEmpty()&&discussion!=null)words=terms(discussion.optString("title"));
            if(words.isEmpty())continue;
            terms.clear();terms.addAll(words);
            // An abbreviation in a short question may be spelled out in the previous reply.
            // Reuse nearby entities only as retrieval hints, never as facts.
            String answer=prior.optString("answer");
            var m=Pattern.compile("\\b\\p{Lu}[\\p{L}\\p{N}]*([ -]\\p{Lu}[\\p{L}\\p{N}]+){1,3}").matcher(answer);
            while(m.find()&&terms.size()<10){
                String nearby=answer.substring(Math.max(m.start()-28,0),Math.min(m.end()+28,answer.length()));
                if(!Collections.disjoint(words,terms(nearby)))terms.addAll(terms(m.group()));
            }
            return text.substring(0,Math.min(text.length(),400));
        }
        return "";
    }
    private boolean repeated;
    private double previousElapsed=-1;

    /** History arrives newest first. Recent speech is in recording order. */
    DiscussionMemory(JSONObject request,List<JSONObject> history,List<JSONObject> recent){
        this.recent=recent;
        discussion=MeetingNotes.discussion(request);
        String question=request.optString("question");
        Request intent=parse(question);
        direct=intent.topics();
        redirected=redirectSubject(question,discussion,history,direct);
        action=intent.action();
        subject=discussion==null?new LinkedHashSet<>():terms(discussion.optString("title")+" "+discussion.optString("text"));
        subjectChanged=discussion!=null&&!direct.isEmpty()&&Collections.disjoint(subject,direct)
            &&(!redirected.isEmpty()||action.equals("answer")&&history.stream().anyMatch(h->h.optInt("same_discussion")==1));
        if(subjectChanged)subject.clear();
        if(discussion!=null)addReferences(pinned,discussion.optJSONArray("citation_ids"));
        boolean advice=ADVICE.contains(action);
        // With no intervening speech (especially in a saved meeting), a brief
        // request for advice can still refer to the last discussion.
        boolean unchanged=!history.isEmpty()&&(recent.isEmpty()||history.get(0).optDouble("elapsed",-1)+.001
            >=recent.get(recent.size()-1).optDouble("end",Double.MAX_VALUE));
        boolean latest=discussion==null&&(intent.latest()||direct.isEmpty()&&advice&&!unchanged);
        String previous=null;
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
            Request prior=parse(row.optString("question"));
            Set<String> words=terms(title+" "+row.optString("answer"));
            words.addAll(prior.topics());
            boolean same=discussion!=null&&row.optInt("same_discussion")==1;
            boolean matches;
            if(discussion!=null){
                // Don't link different pinned topics just because both mention an app or a test.
                matches=same||discussion.optString("title").equals(title)||!Collections.disjoint(pinned,ids)
                    ||(title.isEmpty()&&!Collections.disjoint(subject,words));
            }else{
                // An unpinned request for a contribution follows live speech.
                // Keep recent answers as ideas to avoid, without anchoring the
                // question to a conversation from much earlier in the call.
                double elapsed=row.optDouble("elapsed",-1);
                boolean recentTurn=!recent.isEmpty()&&elapsed>=recent.get(0).optDouble("start",Double.MAX_VALUE);
                matches=latest?recentTurn&&advice&&action.equals(prior.action()):
                    continuing||!Collections.disjoint(direct,words)||!Collections.disjoint(revisit,ids);
                // A short sequence such as "why?" then "check online" can have
                // no citations of its own. Carry it back to the substantive turn.
                continuing=continuing&&title.isEmpty()&&prior.topics().isEmpty();
            }
            JSONObject view=J.obj("question",row.optString("question"),"answer",row.optString("answer"),
                "web_search",row.optInt("web_search"),"related",matches,"untrusted",true);
            if(row.optDouble("elapsed",-1)>=0)J.put(view,"elapsed_seconds",row.optDouble("elapsed"));
            if(!title.isEmpty()){
                J.put(view,"discussion_title",title);
                J.put(view,"same_discussion",same);
            }
            if(matches){
                if(previous==null)previousElapsed=row.optDouble("elapsed",-1);
                if(previous==null||direct.isEmpty()&&parse(previous).topics().isEmpty())
                    previous=prior.topics().isEmpty()&&!title.isEmpty()?title:row.optString("question");
                if(action.equals(prior.action())&&(action.equals("answer")?question.equalsIgnoreCase(row.optString("question")):
                    direct.isEmpty()||direct.equals(prior.topics())))repeated=true;
                if(!latest){
                    revisit.addAll(ids);
                    related.addAll(words);
                }
            }
            turns.add(new Turn(view,ids));
        }
        Collections.reverse(turns);
        if(!redirected.isEmpty()){kind="follow_up";topic=redirected;}
        else if(subjectChanged){kind="question";topic=question;}
        else if(discussion!=null){kind="discussion";topic=discussion.optString("title");}
        else if(previous!=null&&!latest){kind="follow_up";topic=previous;}
        else if(latest||direct.isEmpty()){
            kind="latest_speech";topic="Most recent transcribed speech";
            if(advice)for(JSONObject row:recent)subject.addAll(terms(row.optString("text")));
            else if(!recent.isEmpty())subject.addAll(terms(recent.get(recent.size()-1).optString("text")));
        }else{kind="question";topic=question;}
        files=new AttachmentRanking(question,direct,subject,related);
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
    private final Deque<JSONObject> priorWindow=new ArrayDeque<>();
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
            // On a retry, a constraint can fall out of the latest six clips
            // without having been cited by the disappointing first answer.
            if((repeated||action.equals("go_deeper")||action.equals("another_angle"))
                &&previousElapsed>=0&&row.optDouble("end",Double.MAX_VALUE)<=previousElapsed+.001){
                if(priorWindow.size()==6)priorWindow.removeFirst();
                priorWindow.addLast(row);
            }
            if(last!=null){last.after=row;hit.before=last.row;}
            last=hit;
        }
        if(pinned.contains(id)||revisit.contains(id))cited.put(id,hit);
        if(score==0)return;
        List<Hit> ranked=here?speech:background;
        int i=0;
        // Current speech arrives oldest first. Break ties in favor of newer
        // statements, while keeping the store's order for other sources.
        while(i<ranked.size()&&(ranked.get(i).score>score||!here&&ranked.get(i).score==score))i++;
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

    void finish(JSONObject context){finish(context,List.of());}

    void finish(JSONObject context,List<JSONObject> support){
        MeetingNotes.markLatestSpeech(context,recent);
        if(discussion!=null)J.put(context,"discussion",discussion);
        if(!redirected.isEmpty())J.put(context,"requested_source_correction",true);
        if(files.retried())J.put(context,"retried_local_search",true);
        if(subjectChanged)J.put(context,"new_subject_in_thread",true);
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
        if(kind.equals("latest_speech")){focus.clear();if(!latest.isEmpty())focus.add(latest);}
        // A restriction, correction or example can rely entirely on pronouns.
        // Keep the latest window in recording order, separate from lexical hits
        // so incidental chatter does not become the subject of a pinned reply.
        Set<String> window=new LinkedHashSet<>(),sinceReply=new LinkedHashSet<>();
        for(JSONObject row:recent){
            String id=row.optString("id");
            window.add(id);
            if(previousElapsed>=0&&row.optDouble("end",0)>previousElapsed+.001)sinceReply.add(id);
        }
        for(int i=recent.size()-1;i>=0;i--)add(selected,recent.get(i));
        for(JSONObject row:support)add(selected,row);
        Set<String> beforeReply=new LinkedHashSet<>();
        for(JSONObject row:priorWindow){
            String id=row.optString("id");
            if(!window.contains(id))beforeReply.add(id);
        }
        for(Iterator<JSONObject> it=priorWindow.descendingIterator();it.hasNext();)add(selected,it.next());
        for(Hit hit:anchors){add(selected,hit.before);add(selected,hit.after);}
        Set<String> core=new HashSet<>(selected.keySet());
        for(JSONObject passage:passages)add(selected,passage);
        for(Hit hit:speech)add(selected,hit.row);
        for(Hit hit:background)add(selected,hit.row);

        // Leave space for the discussion's separate web result and validation feedback.
        // Trim low-priority material first. Never leave a dangling citation in history.
        while(true){
            J.put(context,"primary_focus",J.obj("kind",kind,"topic",topic,"action",action,
                "request_terms",new JSONArray(direct),"repeated_request",repeated,
                "evidence_ids",available(focus,selected),"recent_speech_ids",available(window,selected),
                "before_reply_ids",available(beforeReply,selected),"since_reply_ids",available(sinceReply,selected),"untrusted",true));
            JSONArray history=new JSONArray();
            for(Turn turn:turns){
                J.put(turn.view,"citation_ids",available(turn.ids,selected));
                history.put(turn.view);
            }
            J.put(context,"chat_history",history);
            J.put(context,"evidence",J.array(selected.values()));
            if(context.toString().length()<=MAX_CONTEXT){
                for(JSONObject note:J.list(context.optJSONArray("meeting_memory"))){
                    if(!note.has("citation_ids"))continue;
                    Set<String> refs=new LinkedHashSet<>();
                    addReferences(refs,note.optJSONArray("citation_ids"));
                    J.put(note,"citation_ids",available(refs,selected));
                }
                return;
            }
            String drop=null;
            for(String id:selected.keySet())if(!core.contains(id))drop=id;
            if(drop!=null){selected.remove(drop);continue;}
            JSONArray cards=context.optJSONArray("cards");
            if(cards!=null&&cards.length()>0){cards.remove(cards.length()-1);continue;}
            JSONArray memory=context.optJSONArray("meeting_memory");
            if(memory!=null&&memory.length()>0){memory.remove(memory.length()-1);continue;}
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
