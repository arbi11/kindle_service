package com.arbi11.quib27;

import org.json.JSONObject;
import java.util.*;
import java.util.regex.*;

/** Ranks only the file passages the store has authorized for this request.
 * Keep a bounded set per upload so one long file cannot bury a second version. */
final class AttachmentRanking {
    private static final int MAX_FILES=12, MAX_PASSAGES=12;
    private static final Pattern FILE=Pattern.compile("\\b(attached|uploaded|attachments?|uploads?|files?|documents?|versions?|decks?|slides?|pages?|sheets?|spreadsheets?|workbooks?|images?|pdf|pptx|docx|xlsx|csv|txt|chatgpt|claude|chats?|conversations?|html|markdown)\\b");
    private static final Pattern MULTIPLE=Pattern.compile("\\b(compare|both|versus|vs|differences?|versions|files|documents|uploads|attachments|decks|workbooks|spreadsheets|images)\\b");
    private static final Pattern LOCATION=Pattern.compile("\\b(page|slide|paragraph|row|passage|message)s?\\s*#?\\s*(\\d{1,9})\\b(?:\\s*[-–]\\s*(\\d{1,9})\\b)?");
    private record Location(String unit,int first,int last) {
        boolean overlaps(Location other){
            return unit.equals(other.unit)&&first<=other.last&&other.first<=last;
        }
    }

    private static List<Location> locations(String text){
        Matcher match=LOCATION.matcher(text);
        List<Location> result=new ArrayList<>();
        while(match.find()){
            int first=Integer.parseInt(match.group(2));
            result.add(new Location(match.group(1),first,match.group(3)==null?first:Integer.parseInt(match.group(3))));
        }
        return result;
    }

    private final String query;
    private final Set<String> direct,subject,related;
    private final List<Location> targets;
    private final boolean requested,multiple;
    private final List<List<Hit>> groups=new ArrayList<>();
    private int position;
    private final boolean slide,chat,project,sourceCorrection;
    private boolean matchedSource,secondPass;
    boolean needsSecondPass(){
        return !matchedSource&&requested&&!direct.isEmpty()&&(slide||chat||sourceCorrection||project);
    }
    List<String> retryTerms(){
        secondPass=true;
        return indexTerms().stream().filter(w->w.length()>1).limit(6).toList();
    }
    String requestedKind(){return slide?"pptx":chat?"chat":"";}
    boolean retried(){return secondPass;}

    AttachmentRanking(String query){this(query,DiscussionMemory.terms(query),Set.of(),Set.of());}
    AttachmentRanking(String query,Set<String> topics,Set<String> subject,Set<String> related){
        this.query=query.toLowerCase(Locale.ROOT).replace('_',' ');
        slide=this.query.matches("(?s).*\\b(slides?|decks?|pptx|presentation)\\b.*");
        chat=this.query.matches("(?s).*\\b(chats?|chatgpt|claude|conversations?)\\b.*");
        project=this.query.matches("(?s).*\\bproject (files?|documents?|context)\\b.*");
        sourceCorrection=redirects(query);
        this.subject=subject;
        this.related=related;
        targets=locations(this.query);
        requested=!targets.isEmpty()||FILE.matcher(this.query).find();
        multiple=MULTIPLE.matcher(this.query).find();
        direct=new LinkedHashSet<>();
        for(String word:topics){
            if(word.contains("_"))direct.addAll(DiscussionMemory.terms(word.replace('_',' ')));
            else direct.add(word);
        }
        if(requested)direct.removeIf(t->SOURCE_WORDS.matcher(t).matches());
        if(requested)direct.removeAll(List.of("attached","uploaded","attachment","file","files","document","documents",
            "summarize","summary","compare","version","versions","latest"));
    }

    private static final Pattern SOURCE_WORDS=Pattern.compile("\\b(?:files?|attachments?|documents?|uploads?|project|meeting|deck[s]?|slides?|chatgpt|claude|chats?|conversations?|presentations?|spreadsheet[s]?|pdf|dude|look|search|read|use|find|already|actually|just|shared|added|uploaded|attached|instead|source|there|see|try)\\b");
    private static final Pattern SOURCE_ONLY=Pattern.compile("\\b(?:it|that|this|those|there|they|them|again|look|actually|already|search|check|from|in|use|try|read)\\b");
    static boolean redirects(String query){
        String q=query.toLowerCase(Locale.ROOT);
        return FILE.matcher(q).find() && SOURCE_ONLY.matcher(q).find() &&
            DiscussionMemory.terms(SOURCE_WORDS.matcher(q).replaceAll(" ")).isEmpty();
    }
    boolean matchesLocation(String locator){
        for(Location location:locations(locator.toLowerCase(Locale.ROOT)))
            if(targets.stream().anyMatch(location::overlaps))return true;
        return false;
    }
    boolean hasLocation(){return !targets.isEmpty();}
    boolean matchesTitle(String title){
        return !Collections.disjoint(direct,DiscussionMemory.terms(title.toLowerCase(Locale.ROOT).replace('_',' ')));
    }
    // Only word tokens are admitted into the MATCH expression. No raw FTS operators.
    List<String> indexTerms(){
        Set<String> terms=new LinkedHashSet<>(direct);
        terms.addAll(subject);terms.addAll(related);
        return terms.stream().flatMap(t->Arrays.stream(t.split("[^\\p{L}\\p{M}\\p{N}]+")))
            .filter(t->!t.isEmpty()&&t.length()<72).distinct().limit(28).toList();
    }
    boolean requested(){return requested;}

    private record Hit(JSONObject row,int score,int position){
        String group(){return row.optString("source_group");}
        boolean meeting(){return "meeting".equals(row.optString("source_scope"));}
        long attached(){return row.optLong("attached_at");}
    }
    private static final Comparator<Hit> BEST=Comparator.comparingInt(Hit::score)
        .thenComparing(Hit::meeting).thenComparingLong(Hit::attached).reversed();

    void consider(JSONObject row){
        String text=row.optString("text");
        if(text.isBlank())return;
        String title=row.optString("source_title").toLowerCase(Locale.ROOT).replace('_',' ');
        String locator=row.optString("locator").toLowerCase(Locale.ROOT);
        // Don't let terms in an earlier answer choose the file for a new
        // generic request like "summarize the attached file".
        int score=0;
        if(!requested||!direct.isEmpty()){
            Set<String> words=DiscussionMemory.terms(text);
            if(!Collections.disjoint(words,direct)&&(!project||"project".equals(row.optString("source_scope")))&&
                    (requestedKind().isEmpty()||requestedKind().equals(row.optString("source_kind"))))matchedSource=true;
            words.addAll(DiscussionMemory.terms(title+" "+locator+" "+row.optString("source_kind")));
            score=DiscussionMemory.score(words,direct,subject,related);
            if(direct.size()>1&&words.containsAll(direct))score+=36;
            if(sourceCorrection&&!direct.isEmpty()&&Collections.disjoint(words,direct))score=0;
        }
        String kind=row.optString("source_kind");
        if(slide&&(kind.equals("pptx")||locator.startsWith("slide ")))score+=40;
        if(chat&&kind.equals("chat"))score+=48;
        if(project&&"project".equals(row.optString("source_scope")))score+=16;
        if(title.length()>=3&&query.contains(title))score+=128;
        if(chat&&kind.equals("chat")){
            boolean user=query.matches("(?s).*\\b(my|user|human) (messages?|answers?|prompts?|questions?)\\b.*");
            boolean assistant=query.matches("(?s).*\\b(assistant|bot|chatgpt|claude) (messages?|reply|replies|answers?)\\b.*");
            if(user&&"user".equals(row.optString("role"))||assistant&&"assistant".equals(row.optString("role")))score+=48;
        }
        if(hasLocation()&&matchesLocation(locator))score+=96;
        // A generic request still needs evidence, even when the file contains
        // none of the words in "summarize the attached report".
        if(!requested&&score==0)return;
        Hit hit=new Hit(row,score,position++);
        List<Hit> group=null;
        for(List<Hit> existing:groups)if(existing.get(0).group().equals(hit.group())){group=existing;break;}
        if(group==null){group=new ArrayList<>();groups.add(group);}
        group.add(hit);
        group.sort(BEST);
        if(group.size()>MAX_PASSAGES)trim(group);
        groups.sort((a,b)->BEST.compare(a.get(0),b.get(0)));
        if(groups.size()>MAX_FILES)groups.remove(MAX_FILES);
    }

    // Equal scores retain scan order. Drop the most crowded interior passage
    // among the lowest scores so a long summary spans the beginning, middle and end.
    private static void trim(List<Hit> group){
        int drop=MAX_PASSAGES,smallest=Integer.MAX_VALUE;
        for(int i=MAX_PASSAGES-1;i>0&&group.get(i-1).score==group.get(MAX_PASSAGES).score;i--){
            int gap=group.get(i+1).position-group.get(i-1).position;
            if(gap<smallest){drop=i;smallest=gap;}
        }
        group.remove(drop);
    }

    List<JSONObject> selected(){
        List<JSONObject> result=new ArrayList<>();
        if(groups.isEmpty())return result;
        if(multiple){
            // Compare distinct uploads before spending the budget on extra pages.
            for(int i=0;i<MAX_PASSAGES;i++)for(List<Hit> group:groups){
                if(i<group.size())result.add(group.get(i).row);
                if(result.size()==MAX_PASSAGES)return result;
            }
        }else if(requested&&!sourceCorrection){
            for(Hit hit:groups.get(0))result.add(hit.row);
        }else{
            List<Hit> hits=new ArrayList<>();
            for(List<Hit> group:groups)hits.addAll(group);
            hits.sort(BEST);
            for(int i=0;i<Math.min(MAX_PASSAGES,hits.size());i++)result.add(hits.get(i).row);
        }
        return result;
    }
}
