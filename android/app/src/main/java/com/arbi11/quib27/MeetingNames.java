package com.arbi11.quib27;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONObject;

/** Derive display labels locally. Manual exports continue to use the stored title. */
final class MeetingNames {
    private MeetingNames() {}
    private static final DateTimeFormatter STAMP=DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm",Locale.ROOT);
    // Old WebViews used toLocaleDateString() (including direction marks) when left blank.
    private static final Pattern DEFAULT=Pattern.compile("Meeting · [\\p{Nd}./\\-\\p{Cf} ]{5,18}(?: \\d\\d:\\d\\d)?");
    private static final Pattern AGENDA=Pattern.compile(
        "(?iu)\\b(?:today(?:'s|’s) (?:topic|focus|agenda) is|(?:the )?(?:focus|purpose) of (?:this|today(?:'s|’s)) (?:call|meeting) is(?: to)?|"+
        "(?:let['’]s|we(?:'re|’re| are) (?:here|going) to|we need to|today we(?:'ll|’ll| will)) "+
        "(?:discuss|review|cover|talk about|go (?:through|over)|focus on)|welcome to) +([^.!?,;:\\n]{4,72})(?=[.!?,;:]|$)");
    private static final Pattern SKIP=Pattern.compile(
        "(?iu)\\d{5}|\\b(?:https?|www|password|passcode|secret|token|key|pin|number|this|that|something|things|it|everyone|today|here|again)\\b"+
        "|(?:^| )(?:and|or|on|of|for|to|in|with|a|an|the)$|^(?:weekly|monthly|regular|team)? ?(?:meeting|call)$");
    private static final Pattern SHORT=Pattern.compile("[\\p{L}\\p{M}\\d ’'&()-]{5,56}");
    static String stamp(long start){
        return "Meeting · "+STAMP.format(Instant.ofEpochMilli(start).atZone(ZoneId.systemDefault()));
    }
    // Share the exact locale-specific time with the header and opt-in Drive folders.
    // Preserve the date-bearing title separately for history search and legacy clients.
    static String timedLabel(long start){
        return "Meeting · "+DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)
            .withLocale(Locale.getDefault()).format(Instant.ofEpochMilli(start).atZone(ZoneId.systemDefault()));
    }
    static boolean automatic(JSONObject m){
        if(!"microphone".equals(m.optString("mode")))return false;
        if(!m.isNull("auto_title"))return m.optInt("auto_title")==1;
        String title=m.optString("title");
        return title.equals("Meeting")||DEFAULT.matcher(title).matches();
    }
    // Prefer a short, explicit topic over guessing from an arbitrary sentence.
    static String topic(String speech){
        Matcher matcher=AGENDA.matcher(J.normal(speech));
        while(matcher.find()){
            String subject=matcher.group(1).trim().replaceFirst("(?iu)^(?:our|the) +","");
            if(!SHORT.matcher(subject).matches()||subject.split(" ").length>8||SKIP.matcher(subject).find())continue;
            return subject.substring(0,1).toUpperCase(Locale.getDefault())+subject.substring(1);
        }
        return "";
    }
}
