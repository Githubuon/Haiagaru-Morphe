package app.morphe.extension.chmate;

import java.net.URI;
import java.text.Normalizer;
import java.util.*;
import java.util.regex.*;

/** Conservative title and part-number hints, never proof that a thread is a successor. */
public final class RelatedThreadRules {
    private static final Pattern URL = Pattern.compile("^/test/read\\.cgi/([A-Za-z0-9_-]+)/([0-9]{9,11})/?(?:.*)?$");
    private static final Pattern SHITARABA_URL = Pattern.compile("^/bbs/read\\.cgi/([A-Za-z0-9_-]+)/([0-9]{1,10})/([0-9]{9,11})/?(?:.*)?$");
    private static final Pattern WORD = Pattern.compile("[a-z][a-z0-9_-]{2,}|[\\p{IsHan}]{2,}|[ァ-ヶー]{3,}");
    private static final String JP_NUMBER="0-9零〇一二三四五六七八九十百千万";
    private static final Pattern PART_NUMBER = Pattern.compile("(?i)(?:part|パート|第|その|BS|★|☆|#)\\s*(["+JP_NUMBER+"]+)");
    private static final Pattern NUMBER_TOKEN = Pattern.compile("["+JP_NUMBER+"]+");
    private static final Pattern PAREN_NUMBER = Pattern.compile("[（(]\\s*["+JP_NUMBER+"]+\\s*[）)]");
    private static final Pattern SUBJECT_ROW = Pattern.compile("^(\\d{9,11})(?:\\.dat<>|\\.cgi,)(.*?)(?: \\((\\d{1,7})\\))?$");
    private static final Set<String> STOP = new HashSet<>(Arrays.asList("part","thread","test","スレ","スレッド","更新","速報","質問","雑談","総合","実況"));
    public static final class Source {
        public final String board, origin; public final long id; public final boolean shitaraba;
        Source(String b,String o,long i,boolean s){board=b;origin=o;id=i;shitaraba=s;}
    }
    public static final class Row {
        public final long id; public final String title; public final int score,replies;
        Row(long i,String t,int s,int r){id=i;title=t;score=s;replies=r;}
    }
    public static Source source(String url) {
        try {
            URI u=URI.create(url); String path=u.getPath();Matcher m=URL.matcher(path);
            String host=u.getHost()==null?"":u.getHost().toLowerCase(Locale.ROOT),origin;
            if(u.getUserInfo()!=null||u.getPort()!=-1
                    ||!("http".equalsIgnoreCase(u.getScheme())||"https".equalsIgnoreCase(u.getScheme())))return null;
            if(("jbbs.shitaraba.net".equals(host)||"jbbs.livedoor.jp".equals(host))&&(m=SHITARABA_URL.matcher(path)).matches())
                return new Source(m.group(1)+"/"+m.group(2),"https://jbbs.shitaraba.net",Long.parseLong(m.group(3)),true);
            m=URL.matcher(path);if(!m.matches())return null;
            if("bbs.eddibb.cc".equals(host))origin="https://bbs.eddibb.cc";
            else if(host.equals("bbspink.com")||host.endsWith(".bbspink.com")
                    ||host.equals("2ch.sc")||host.endsWith(".2ch.sc"))origin="https://"+host;
            else if(host.matches("[a-z0-9-]+\\.5ch\\.(?:io|net)")
                    &&!host.equals("itest.5ch.io")&&!host.equals("itest.5ch.net")
                    &&!host.equals("kako.5ch.io")&&!host.equals("kako.5ch.net"))
                origin="https://"+host.replaceFirst("\\.5ch\\.net$",".5ch.io");
            else return null;
            return new Source(m.group(1),origin,Long.parseLong(m.group(2)),false);
        } catch(RuntimeException e){return null;}
    }
    public static String clean(String title) {
        if(title==null)return "";
        String s=Normalizer.normalize(title,Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        return s.replaceAll("\\s*\\[[^\\[\\]\\s]+★]$","")
                .replaceAll("w{2,}|草+", " ")
                .replaceAll("(?i)(?:part|パート|第|その|★|☆|#)\\s*["+JP_NUMBER+"]+", " ")
                .replaceAll("[^\\p{L}\\p{N}]+"," ").trim();
    }
    /** Finds an explicit part marker first, otherwise a trailing Arabic/kanji number. */
    private static int partNumber(String title){
        if(title==null)return -1;
        String normalized=Normalizer.normalize(title,Normalizer.Form.NFKC);
        normalized=PAREN_NUMBER.matcher(normalized).replaceAll(" ");
        Matcher marked=PART_NUMBER.matcher(normalized);String found=null;
        while(marked.find())found=marked.group(1);
        if(found==null){Matcher token=NUMBER_TOKEN.matcher(normalized);while(token.find())found=token.group();}
        return found==null?-1:parseNumber(found);
    }
    private static int parseNumber(String value){
        try{return Integer.parseInt(value);}catch(NumberFormatException ignored){}
        if(value==null||value.isEmpty())return -1;
        String units="十百千";
        if(value.indexOf('十')<0&&value.indexOf('百')<0&&value.indexOf('千')<0&&value.indexOf('万')<0){
            StringBuilder out=new StringBuilder();
            for(int i=0;i<value.length();i++){int n=kanjiDigit(value.charAt(i));if(n<0)return -1;out.append(n);}
            try{return Integer.parseInt(out.toString());}catch(NumberFormatException ignored){return -1;}
        }
        long total=0,section=0;int number=0;
        for(int i=0;i<value.length();i++){
            char c=value.charAt(i);int digit=kanjiDigit(c);
            if(digit>=0){number=digit;continue;}
            if(c=='万'){section+=number;total+=section*10000L;section=0;number=0;continue;}
            int unit=units.indexOf(c);
            if(unit>=0){int scale=unit==0?10:unit==1?100:1000;section+=(long)(number==0?1:number)*scale;number=0;continue;}
            return -1;
        }
        long result=total+section+number;return result>Integer.MAX_VALUE?-1:(int)result;
    }
    private static int kanjiDigit(char c){
        switch(c){case '〇':case '零':return 0;case '一':return 1;case '二':return 2;case '三':return 3;
            case '四':return 4;case '五':return 5;case '六':return 6;case '七':return 7;case '八':return 8;case '九':return 9;
            default:return -1;}
    }
    private static String withoutNumbers(String value){return value.replaceAll("[0-9零〇一二三四五六七八九十百千万]+"," ").replaceAll("\\s+"," ").trim();}
    private static String withoutTrailingNumber(String value){
        return value.replaceFirst("(?:part\\s*)?["+JP_NUMBER+"]+$","").trim();
    }
    private static Set<String> words(String title) {
        Set<String> out=new LinkedHashSet<>();Matcher m=WORD.matcher(clean(title));
        while(m.find()&&out.size()<32)if(!STOP.contains(m.group()))out.add(m.group());
        return out;
    }
    public static int score(String original,long originId,String title,long id) {
        return scoreInternal(original,originId,title,id,false);
    }
    private static int automaticScore(String original,long originId,String title,long id) {
        return scoreInternal(original,originId,title,id,true);
    }
    private static int scoreInternal(String original,long originId,String title,long id,boolean automatic) {
        if(id<=originId || title==null||title.length()>2048)return 0;
        int currentPart=partNumber(original),candidatePart=partNumber(title);
        String a=clean(original),b=clean(title);
        if(a.isEmpty()||b.isEmpty())return 0;
        boolean sameNumberedSeries=currentPart>=0&&candidatePart>currentPart
                &&!withoutNumbers(a).isEmpty()&&withoutNumbers(a).equals(withoutNumbers(b));
        if(!automatic&&id-originId>7*86400L)return 0;
        if(a.equals(b))return automatic?automaticPartScore(currentPart,candidatePart):partScore(currentPart,candidatePart);
        if(automatic){
            String currentBase=withoutTrailingNumber(a),candidateBase=withoutTrailingNumber(b);
            if(!currentBase.isEmpty()&&currentBase.equals(candidateBase))
                return automaticPartScore(currentPart,candidatePart);
        }
        if(sameNumberedSeries)
            return automatic?automaticPartScore(currentPart,candidatePart):partScore(currentPart,candidatePart);
        Set<String> aw=words(original),bw=words(title);int common=0,weight=0;
        for(String word:aw)if(bw.contains(word)){common++;weight+=word.matches("[a-z].*")?word.length()*2:word.length();}
        // A distinctive Latin name (e.g. ChMate) can bridge a complete title change.
        if(common==0 || (common==1&&weight<8))return 0;
        int score=30+weight*3+common*5+(!automatic&&id-originId<=86400?10:0);
        if(currentPart>=0&&candidatePart>=0){
            int delta=candidatePart-currentPart;
            if(delta==1)score+=30;
            else if(delta>1)score+=Math.max(0,18-(delta-2)*3);
            else score-=25;
        }
        return Math.max(1,Math.min(95,score));
    }
    private static int partScore(int current,int candidate){
        if(current<0||candidate<0)return 100;
        int delta=candidate-current;
        if(delta==1)return 100;
        if(delta>1)return Math.max(55,90-Math.min(35,(delta-2)*8));
        return 55;
    }
    private static int automaticPartScore(int current,int candidate){
        if(current<0&&candidate<0)return 100;
        if(current>=0&&candidate<0)return 70;
        if(current<0)return 70;
        int delta=candidate-current;
        if(delta==1)return 100;
        if(delta>1)return Math.max(75,90-Math.min(15,(delta-2)*5));
        if(delta==0)return 60;
        return 25;
    }
    private static int partRank(String currentTitle,String candidateTitle){
        int current=partNumber(currentTitle),candidate=partNumber(candidateTitle);
        if(current<0||candidate<0)return 0;
        int delta=candidate-current;
        if(delta>0)return 100000-delta;
        if(delta==0)return -1000;
        return -10000+delta;
    }
    public static List<Row> candidates(String subject,String title,long originId) {
        return candidates(subject,title,originId,false);
    }
    public static List<Row> automaticCandidates(String subject,String title,long originId) {
        return candidates(subject,title,originId,true);
    }
    private static List<Row> candidates(String subject,String title,long originId,boolean automatic) {
        Map<Long,Row> rows=new HashMap<>();
        for(String line:subject.split("\\r?\\n")) {
            Matcher m=SUBJECT_ROW.matcher(line);
            if(!m.matches())continue;
            long id=Long.parseLong(m.group(1));String text=m.group(2);int replies=m.group(3)==null?0:PostLimitRules.positive(m.group(3));
            int score=automatic?automaticScore(title,originId,text,id):score(title,originId,text,id);
            if(score>0)rows.put(id,new Row(id,text,score,replies));
        }
        List<Row> out=new ArrayList<>(rows.values());
        if(automatic)out.sort(Comparator.comparingInt((Row r)->r.score).reversed()
                .thenComparing(Comparator.comparingInt((Row r)->r.replies).reversed())
                .thenComparingLong(r->r.id));
        else out.sort(Comparator.comparingInt((Row r)->r.score).reversed()
                .thenComparing(Comparator.comparingInt((Row r)->partRank(title,r.title)).reversed())
                .thenComparing(Comparator.comparingLong((Row r)->r.id).reversed()));
        return out.size()>30?new ArrayList<>(out.subList(0,30)):out;
    }
    public static boolean listed(String subject,long id){return Pattern.compile("(?m)^"+id+"(?:\\.dat<>|\\.cgi,)").matcher(subject).find();}
}
