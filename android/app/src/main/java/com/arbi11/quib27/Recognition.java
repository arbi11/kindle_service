package com.arbi11.quib27;

import java.util.*;
import java.util.regex.*;

/** Keep project prose out of recognition and unverified recognition out of evidence. */
final class Recognition {
    private Recognition() {}
    private static final String INSTRUCTION="Transcribe only audible speech. Leave silence blank.";
    private static final Pattern TERMS=Pattern.compile("(?im)^[ \\t]*(?:vocabulary|terms)[ \\t]*:[ \\t]*([^\\r\\n]+)");
    private static final Pattern TERM=Pattern.compile("[\\p{L}\\p{M}][\\p{L}\\p{M}\\p{N}'’-]{0,23}(?: [\\p{L}\\p{M}][\\p{L}\\p{M}\\p{N}'’-]{0,23})?");
    private static final Pattern SEPARATORS=Pattern.compile("[^\\p{L}\\p{M}\\p{N}]+");

    // Only a deliberately labelled glossary in the project brief opts into
    // sending names. No document, project narrative or earlier ASR is appended.
    static String prompt(String brief){
        Matcher line=TERMS.matcher(brief);
        if(!line.find())return INSTRUCTION;
        Set<String> words=new LinkedHashSet<>();
        int length=0;
        for(String value:line.group(1).split("[,;]")){
            String term=value.strip();
            if(!TERM.matcher(term).matches()||words.contains(term))continue;
            length+=term.length()+(words.isEmpty()?0:2);
            if(length>96||words.size()==8)break;
            words.add(term);
        }
        return words.isEmpty()?INSTRUCTION:INSTRUCTION+" Spellings: "+String.join(", ",words);
    }

    static String reason(String text,String prompt,PcmActivity.Level level){
        if(text.isBlank())return "empty";
        String words=normalize(text);
        if(words.contains(normalize(INSTRUCTION))||words.contains("mark unclear speech rather than inventing it")||
            words.contains("context and names previous speech")||
            words.startsWith("previous speech ")&&text.contains(":"))return "echo";
        // A recognizer can emit the glossary itself even with a strong signal.
        // Keep genuine short mentions of names and terms.
        if(prompt.length()>INSTRUCTION.length()){
            String terms=normalize(prompt.substring(INSTRUCTION.length()));
            if(words.contains(terms)||terms.length()>35&&words.equals(terms.substring("spellings ".length())))return "echo";
        }
        // This includes plausible names, dates and numbers without any obvious
        // prompt overlap. Preserve the candidate for the person to review.
        return level==PcmActivity.Level.LOW?"low_input":"speech";
    }

    static String blankReason(PcmActivity.Level activity) {
        return switch(activity){
            case CLEAR -> "possible_speech";
            case LOW -> "quiet";
            default -> "empty";
        };
    }
    private static String normalize(String text){
        return SEPARATORS.matcher(text.toLowerCase(Locale.ROOT)).replaceAll(" ").strip();
    }
}
