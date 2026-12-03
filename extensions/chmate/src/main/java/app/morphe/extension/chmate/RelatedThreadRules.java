package app.morphe.extension.chmate;

import java.net.URI;
import java.text.Normalizer;
import java.util.*;
import java.util.regex.*;

/** Conservative title and part-number hints, never proof that a thread is a successor. */
public final class RelatedThreadRules {
    private static final Pattern URL = Pattern.compile("^/test/read\\.cgi/([A-Za-z0-9_-]+)/([0-9]{9,11})/?(?:.*)?$");
    private static final Pattern ITEST_SERVER_URL = Pattern.compile("^/([a-z0-9-]+)/test/read\\.cgi/([A-Za-z0-9_-]+)/([0-9]{9,11})/?(?:.*)?$");
    private static final Pattern SHITARABA_URL = Pattern.compile("^/bbs/read\\.cgi/([A-Za-z0-9_-]+)/([0-9]{1,10})/([0-9]{9,11})/?(?:.*)?$");
    private static final Pattern WORD = Pattern.compile("[a-z][a-z0-9_-]{2,}|[\\p{IsHan}]{2,}|[ァ-ヶー]{3,}");
    private static final Pattern AUTO_WORD = Pattern.compile("[a-z][a-z0-9_-]{1,}|[\\p{IsHan}]{2,}|[ァ-ヶー]{2,}");
    private static final String JP_NUMBER="0-9零〇一二三四五六七八九十百千万";
    private static final Pattern PART_NUMBER = Pattern.compile("(?i)(?:part|パート|第|その|BS|★|☆|#)\\s*(["+JP_NUMBER+"]+)");
    private static final Pattern TRAILING_NUMBER = Pattern.compile("(["+JP_NUMBER+"]+)(?:\\s*(?:スレ目|スレ|回|話))?$");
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
    /** Parses candidate URLs from post bodies, including itest.5ch.io / server-prefixed links. */
    public static Source candidateSource(String url, Source current) {
        Source direct = source(url);
        if (direct != null) return direct;
        try {
            URI u = URI.create(url);
            if (u.getUserInfo() != null || u.getPort() != -1
                    || !("http".equalsIgnoreCase(u.getScheme()) || "https".equalsIgnoreCase(u.getScheme()))) return null;
            String host = u.getHost() == null ? "" : u.getHost().toLowerCase(Locale.ROOT);
            if (!"itest.5ch.io".equals(host) && !"itest.5ch.net".equals(host)) return null;
            String path = u.getPath();
            if (path == null) return null;
            Matcher serverMatch = ITEST_SERVER_URL.matcher(path);
            if (serverMatch.matches()) {
                return new Source(serverMatch.group(2), "https://" + serverMatch.group(1) + ".5ch.io",
                        Long.parseLong(serverMatch.group(3)), false);
            }
            Matcher directMatch = URL.matcher(path);
            if (directMatch.matches() && current != null && is5chOrigin(current.origin)) {
                return new Source(directMatch.group(1), current.origin, Long.parseLong(directMatch.group(2)), false);
            }
        } catch (RuntimeException ignored) {}
        return null;
    }
    public static boolean sameBoardSite(Source current, Source next) {
        if (current == null || next == null) return false;
        if (!current.board.equalsIgnoreCase(next.board)) return false;
        if (current.origin.equalsIgnoreCase(next.origin)) return true;
        return is5chOrigin(current.origin) && is5chOrigin(next.origin);
    }
    private static boolean is5chOrigin(String origin) {
        if (origin == null) return false;
        String lower = origin.toLowerCase(Locale.ROOT);
        return lower.endsWith(".5ch.io") || lower.endsWith(".5ch.net");
    }
    public static int urlSearchThreshold(int value) {
        return value >= 1 && value <= 10000 ? value : 950;
    }
    public static boolean urlSearchHostAllowed(String rawRules, Source source, String rawThreadUrl) {
        if (source == null || rawRules == null) return false;
        String sourceHost = hostOf(source.origin);
        String rawHost = hostOf(rawThreadUrl);
        for (String line : rawRules.split("\\r?\\n")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue;
            for (String token : trimmed.split("[\\s,]+")) {
                if (token.isEmpty()) continue;
                if ("*".equals(token) || "*.*".equals(token)) return true;
                String pattern = normalizeHostRule(token);
                if (pattern.isEmpty()) continue;
                if (hostMatches(sourceHost, pattern) || hostMatches(rawHost, pattern)) return true;
            }
        }
        return false;
    }
    private static String hostOf(String url) {
        if (url == null || url.isEmpty()) return "";
        try {
            String host = URI.create(url).getHost();
            return host == null ? "" : normalizeBoardHost(host.toLowerCase(Locale.ROOT));
        } catch (RuntimeException ignored) {
            return "";
        }
    }
    private static String normalizeHostRule(String token) {
        String s = token.trim().toLowerCase(Locale.ROOT);
        int scheme = s.indexOf("://");
        if (scheme >= 0) s = s.substring(scheme + 3);
        int at = s.lastIndexOf('@');
        if (at >= 0) s = s.substring(at + 1);
        int slash = s.indexOf('/');
        if (slash >= 0) s = s.substring(0, slash);
        int query = s.indexOf('?');
        if (query >= 0) s = s.substring(0, query);
        int hash = s.indexOf('#');
        if (hash >= 0) s = s.substring(0, hash);
        int colon = s.indexOf(':');
        if (colon >= 0) s = s.substring(0, colon);
        if (s.startsWith("*.")) s = s.substring(2);
        return normalizeBoardHost(s);
    }
    private static String normalizeBoardHost(String host) {
        if ("jbbs.livedoor.jp".equals(host)) return "jbbs.shitaraba.net";
        if (host.endsWith(".5ch.net")) return host.substring(0, host.length() - 4) + ".io";
        if ("5ch.net".equals(host)) return "5ch.io";
        return host;
    }
    private static boolean hostMatches(String host, String pattern) {
        if (host == null || host.isEmpty() || pattern.isEmpty()) return false;
        return host.equals(pattern) || host.endsWith("." + pattern);
    }
    private static String stripReporterAndLaugh(String title) {
        if (title == null) return "";
        String s = Normalizer.normalize(title, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        return s.replaceAll("\\s*\\[[^\\[\\]\\s]+★]$", "")
                .replaceAll("w{2,}|草+", " ")
                .trim();
    }
    public static String clean(String title) {
        String s = stripReporterAndLaugh(title);
        if (s.isEmpty()) return "";
        return s.replaceAll("(?i)(?:part|パート|第|その|★|☆|#)\\s*["+JP_NUMBER+"]+", " ")
                .replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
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
    private static int automaticPartNumber(String title){
        if(title==null)return -1;
        String normalized=Normalizer.normalize(title,Normalizer.Form.NFKC)
                .replaceAll("\\s*\\[[^\\[\\]\\s]+★]$","").trim();
        String withoutParens=PAREN_NUMBER.matcher(normalized).replaceAll(" ").trim();
        Matcher marked=PART_NUMBER.matcher(withoutParens);String found=null;
        while(marked.find())found=marked.group(1);
        if(found==null){
            Matcher trailing=TRAILING_NUMBER.matcher(withoutParens);
            if(trailing.find())found=trailing.group(1);
        }
        if(found==null){
            Matcher parenEnd=Pattern.compile("[（(]\\s*(["+JP_NUMBER+"]+)\\s*[）)]$").matcher(normalized);
            if(parenEnd.find())found=parenEnd.group(1);
        }
        if(found==null){Matcher token=NUMBER_TOKEN.matcher(withoutParens);while(token.find())found=token.group();}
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
        return value.replaceFirst("(?:part\\s*)?["+JP_NUMBER+"]+(?:\\s*(?:スレ目|スレ|回|話))?$","").trim();
    }
    private static String meaningfulCompact(String base){
        if(base==null||base.isEmpty())return "";
        StringBuilder out=new StringBuilder();
        for(String token:base.split("\\s+")){
            if(!token.isEmpty()&&!STOP.contains(token))out.append(token);
        }
        return out.toString();
    }
    private static boolean isDistinctiveChar(char c){
        if((c>='a'&&c<='z')||(c>='0'&&c<='9'))return true;
        Character.UnicodeScript script=Character.UnicodeScript.of(c);
        return script==Character.UnicodeScript.HAN||script==Character.UnicodeScript.KATAKANA;
    }
    private static Set<String> words(String title, Pattern pattern) {
        Set<String> out=new LinkedHashSet<>();Matcher m=pattern.matcher(clean(title));
        while(m.find()&&out.size()<32)if(!STOP.contains(m.group()))out.add(m.group());
        return out;
    }
    private static final class MatchMetrics {
        final boolean exact; final int matchedChars; final int titleScore;
        MatchMetrics(boolean exact,int matchedChars,int titleScore){this.exact=exact;this.matchedChars=matchedChars;this.titleScore=titleScore;}
    }
    private static final class ScoredRow {
        final Row row; final boolean exact; final int matchedChars; final int partRank;
        ScoredRow(Row row,boolean exact,int matchedChars,int partRank){this.row=row;this.exact=exact;this.matchedChars=matchedChars;this.partRank=partRank;}
    }
    public static int score(String original,long originId,String title,long id) {
        if(id<=originId || title==null||title.length()>2048)return 0;
        int currentPart=partNumber(original),candidatePart=partNumber(title);
        String a=clean(original),b=clean(title);
        if(a.isEmpty()||b.isEmpty())return 0;
        boolean sameNumberedSeries=currentPart>=0&&candidatePart>currentPart
                &&!withoutNumbers(a).isEmpty()&&withoutNumbers(a).equals(withoutNumbers(b));
        if(id-originId>7*86400L)return 0;
        if(a.equals(b)||sameNumberedSeries)return partScore(currentPart,candidatePart);
        Set<String> aw=words(original,WORD),bw=words(title,WORD);int common=0,weight=0;
        for(String word:aw)if(bw.contains(word)){common++;weight+=word.matches("[a-z].*")?word.length()*2:word.length();}
        // A distinctive Latin name (e.g. ChMate) can bridge a complete title change.
        if(common==0 || (common==1&&weight<8))return 0;
        int score=30+weight*3+common*5+(id-originId<=86400?10:0);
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
    private static int partRank(String currentTitle,String candidateTitle){
        int current=partNumber(currentTitle),candidate=partNumber(candidateTitle);
        if(current<0||candidate<0)return 0;
        int delta=candidate-current;
        if(delta>0)return 100000-delta;
        if(delta==0)return -1000;
        return -10000+delta;
    }
    private static MatchMetrics evaluateAutomaticMatch(String original,long originId,String title,long id) {
        if(id<=originId || title==null||title.length()>2048)return new MatchMetrics(false,0,0);
        int currentPart=automaticPartNumber(original),candidatePart=automaticPartNumber(title);
        String a=clean(original),b=clean(title);
        if(a.isEmpty()||b.isEmpty())return new MatchMetrics(false,0,0);
        String baseA=withoutTrailingNumber(a),baseB=withoutTrailingNumber(b);
        String compactA=meaningfulCompact(baseA),compactB=meaningfulCompact(baseB);
        boolean sameNumberedSeries=currentPart>=0&&candidatePart>=0
                &&!withoutNumbers(a).isEmpty()&&withoutNumbers(a).equals(withoutNumbers(b));
        if(a.equals(b)||(!baseA.isEmpty()&&baseA.equals(baseB))
                ||(!compactA.isEmpty()&&compactA.equals(compactB))
                ||sameNumberedSeries){
            int chars=Math.max(compactA.length(),baseA.replace(" ","").length());
            return new MatchMetrics(true,chars,100);
        }
        if(compactA.isEmpty()||compactB.isEmpty())return new MatchMetrics(false,0,0);
        boolean[] usedA=new boolean[compactA.length()],usedB=new boolean[compactB.length()];
        int matchedChars=0,longestBlock=0; boolean hasDistinctive=false;
        while(true){
            int bestLen=0,bestI=-1,bestJ=-1;
            int[][] dp=new int[compactA.length()+1][compactB.length()+1];
            for(int i=0;i<compactA.length();i++){
                if(usedA[i])continue;
                for(int j=0;j<compactB.length();j++){
                    if(usedB[j]||compactA.charAt(i)!=compactB.charAt(j))continue;
                    int len=dp[i][j]+1;
                    dp[i+1][j+1]=len;
                    if(len>bestLen){bestLen=len;bestI=i-len+1;bestJ=j-len+1;}
                }
            }
            if(bestLen<2)break;
            for(int k=0;k<bestLen;k++){
                usedA[bestI+k]=true;usedB[bestJ+k]=true;
                if(isDistinctiveChar(compactA.charAt(bestI+k)))hasDistinctive=true;
            }
            matchedChars+=bestLen;
            if(bestLen>longestBlock)longestBlock=bestLen;
        }
        if(matchedChars<2)return new MatchMetrics(false,0,0);
        Set<String> aw=words(original,AUTO_WORD),bw=words(title,AUTO_WORD);
        boolean wordHit=false;for(String word:aw)if(bw.contains(word)){wordHit=true;break;}
        double ratio=(2.0*matchedChars)/(compactA.length()+compactB.length());
        boolean qualified=(hasDistinctive&&(longestBlock>=3||wordHit||ratio>=0.22))||longestBlock>=4;
        if(!qualified)return new MatchMetrics(false,0,0);
        int titleScore=(int)Math.round(15+Math.min(45.0,matchedChars*3.0)+ratio*30.0+(wordHit?5.0:0.0));
        return new MatchMetrics(false,matchedChars,Math.max(1,Math.min(95,titleScore)));
    }
    private static int replyBonus(int replies){
        if(replies<=1)return 0;
        return (int)Math.min(8L,Math.round(Math.log1p(replies-1)*1.15));
    }
    private static int automaticPartRank(String currentTitle,String candidateTitle){
        int current=automaticPartNumber(currentTitle),candidate=automaticPartNumber(candidateTitle);
        if(current<0&&candidate<0)return 0;
        if(current<0)return candidate>=2?100-Math.min(99,candidate):0;
        if(candidate<0)return -500;
        int delta=candidate-current;
        if(delta>0)return 100000-delta;
        if(delta==0)return -1000;
        return -10000+delta;
    }
    public static List<Row> candidates(String subject,String title,long originId) {
        Map<Long,Row> rows=new HashMap<>();
        for(String line:subject.split("\\r?\\n")) {
            Matcher m=SUBJECT_ROW.matcher(line);
            if(!m.matches())continue;
            long id=Long.parseLong(m.group(1));String text=m.group(2);
            int replies=m.group(3)==null?0:PostLimitRules.positive(m.group(3));
            int score=score(title,originId,text,id);
            if(score>0)rows.put(id,new Row(id,text,score,replies));
        }
        List<Row> out=new ArrayList<>(rows.values());
        out.sort(Comparator.comparingInt((Row r)->r.score).reversed()
                .thenComparing(Comparator.comparingInt((Row r)->partRank(title,r.title)).reversed())
                .thenComparing(Comparator.comparingLong((Row r)->r.id).reversed()));
        return out.size()>30?new ArrayList<>(out.subList(0,30)):out;
    }
    public static List<Row> automaticCandidates(String subject,String title,long originId) {
        Map<Long,ScoredRow> rows=new HashMap<>();
        for(String line:subject.split("\\r?\\n")) {
            Matcher m=SUBJECT_ROW.matcher(line);
            if(!m.matches())continue;
            long id=Long.parseLong(m.group(1));String text=m.group(2);
            int replies=m.group(3)==null?0:PostLimitRules.positive(m.group(3));
            MatchMetrics metrics=evaluateAutomaticMatch(title,originId,text,id);
            if(metrics.titleScore<=0)continue;
            int displayScore=metrics.exact?100:Math.min(95,metrics.titleScore+replyBonus(replies));
            Row row=new Row(id,text,displayScore,replies);
            rows.put(id,new ScoredRow(row,metrics.exact,metrics.matchedChars,automaticPartRank(title,text)));
        }
        List<ScoredRow> sorted=new ArrayList<>(rows.values());
        sorted.sort((a,b)->{
            int byExact=Boolean.compare(b.exact,a.exact);
            if(byExact!=0)return byExact;
            if(!a.exact){
                int byScore=Integer.compare(b.row.score,a.row.score);
                if(byScore!=0)return byScore;
                int byChars=Integer.compare(b.matchedChars,a.matchedChars);
                if(byChars!=0)return byChars;
            }
            int byPart=Integer.compare(b.partRank,a.partRank);
            if(byPart!=0)return byPart;
            int byReplies=Integer.compare(b.row.replies,a.row.replies);
            if(byReplies!=0)return byReplies;
            return Long.compare(a.row.id,b.row.id);
        });
        int limit=Math.min(30,sorted.size());
        List<Row> out=new ArrayList<>(limit);
        for(int i=0;i<limit;i++)out.add(sorted.get(i).row);
        return out;
    }
    public static boolean listed(String subject,long id){return Pattern.compile("(?m)^"+id+"(?:\\.dat<>|\\.cgi,)").matcher(subject).find();}
}
