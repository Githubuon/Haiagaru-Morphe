package app.morphe.extension.chmate;
public class VerifyRelatedThreadRules {
 static int checks;static void check(boolean b,String s){if(!b)throw new AssertionError(s);checks++;}
 public static void main(String[] args){
  String title="chmate morphe、更新ｗｗｗｗｗｗｗｗｗ";
  String candidate="chmateのスレッド保持数最大1001←これwwwwwwwwwwwwwwwwwwwwwwwwwwwwwwww";
  long id=1792291793L,next=1792294432L;
  check(RelatedThreadRules.score(title,id,candidate,next)>0,"reported title change");
  check(RelatedThreadRules.score(title,id,"天気について語るスレ",next)==0,"unrelated");
  check(RelatedThreadRules.score("雑談 更新",id,"雑談 更新",id)==0,"self excluded");
  check(RelatedThreadRules.score(title,id,candidate,id-1)==0,"older excluded");
  check(RelatedThreadRules.score(title,id,candidate,id+8*86400)==0,"stale excluded");
  check(RelatedThreadRules.score("更新 総合",id,"更新 スレ",next)==0,"generic words excluded");
  check(RelatedThreadRules.score("ChMate part12 [abc★]",id,"chmate Part13 [xyz★]",next)==100,"part reporter normalized");
  check(RelatedThreadRules.source("https://bbs.eddibb.cc/test/read.cgi/liveedge/"+id+"/")!=null,"source");
  check(RelatedThreadRules.source("https://evil.example/test/read.cgi/liveedge/"+id+"/")==null,"host scoped");
  check(RelatedThreadRules.source("https://bbs.eddibb.cc@evil.example/test/read.cgi/liveedge/"+id+"/")==null,"userinfo");
  String subject=next+".dat<>"+candidate+" (1)\n"+(next+1)+".dat<>別の話題 (99)\n"+next+".dat<>"+candidate+" (2)\n";
  var rows=RelatedThreadRules.candidates(subject,title,id);
  check(rows.size()==1&&rows.get(0).id==next,"subject unique candidates");
  check(rows.get(0).title.equals(candidate),"response count stripped");
  check(!RelatedThreadRules.listed(subject,id),"missing source");
  check(RelatedThreadRules.listed(subject+id+".dat<>"+title+" (100)\n",id),"live source");
  check(RelatedThreadRules.candidates("<html>Error</html>",title,id).isEmpty(),"invalid subject");

  String seriesTitle="美味しいラーメンについて語るスレ 10";
  long t1=id+10,t2=id+20,t3=id+30,t4=id+40;
  String rankingSubject=
      t1+".dat<>美味しいラーメンについて語るスレ 12 (10)\n"+
      t2+".dat<>美味しいラーメンについて語るスレ 11 (10)\n"+
      t3+".dat<>美味しいラーメンについて語る本スレ (50)\n"+
      t4+".dat<>美味しいラーメンの麺について (50)\n";
  var ranked=RelatedThreadRules.automaticCandidates(rankingSubject,seriesTitle,id);
  check(ranked.size()==4,"all four candidates matched");
  check(ranked.get(0).id==t2,"closer trailing number 11 beats 12");
  check(ranked.get(1).id==t1,"exact base 12 beats partial matches");
  check(ranked.get(2).id==t3,"more matched chars beats fewer matched chars");

  String tieSubject=
      t1+".dat<>美味しいラーメンについて語るスレ 11 (1)\n"+
      t2+".dat<>美味しいラーメンについて語るスレ 11 (200)\n"+
      t3+".dat<>美味しいラーメンについて語るスレ 11 (1)\n";
  var tieAuto=RelatedThreadRules.automaticCandidates(tieSubject,seriesTitle,id);
  check(tieAuto.size()==3,"all three tie candidates matched");
  check(tieAuto.get(0).id==t2,"higher reply count beats 1-post duplicate");
  check(tieAuto.get(1).id==t1,"same reply count prefers earlier creation time");
  check(tieAuto.get(2).id==t3,"later same-reply-count thread comes last");

  var edgeSource=RelatedThreadRules.source("https://bbs.eddibb.cc/test/read.cgi/liveedge/"+id+"/");
  var fiveSource=RelatedThreadRules.source("https://egg.5ch.net/test/read.cgi/android/"+id+"/");
  var shitaSource=RelatedThreadRules.source("https://jbbs.livedoor.jp/bbs/read.cgi/game/12345/"+id+"/");
  check(RelatedThreadRules.urlSearchHostAllowed("*",edgeSource,null),"wildcard matches edge");
  check(RelatedThreadRules.urlSearchHostAllowed("https://bbs.eddibb.cc\n*.5ch.io",edgeSource,null),"https host matches edge");
  check(RelatedThreadRules.urlSearchHostAllowed("https://bbs.eddibb.cc\n*.5ch.io",fiveSource,"https://egg.5ch.net/test/read.cgi/android/"+id+"/"),"wildcard 5ch matches 5ch.net");
  check(!RelatedThreadRules.urlSearchHostAllowed("https://bbs.eddibb.cc",fiveSource,"https://egg.5ch.io/test/read.cgi/android/"+id+"/"),"edge-only excludes 5ch");
  check(RelatedThreadRules.urlSearchHostAllowed("jbbs.shitaraba.net",shitaSource,null),"shitaraba host matches livedoor alias");
  check(!RelatedThreadRules.urlSearchHostAllowed("",edgeSource,null),"empty host list matches nothing");
  check(RelatedThreadRules.urlSearchThreshold(900)==900,"custom threshold kept");
  check(RelatedThreadRules.urlSearchThreshold(0)==950,"invalid low threshold defaults to 950");
  check(RelatedThreadRules.urlSearchThreshold(10001)==950,"invalid high threshold defaults to 950");

  var itestWithServer=RelatedThreadRules.candidateSource("https://itest.5ch.net/egg/test/read.cgi/android/"+(id+1)+"/",fiveSource);
  var itestNoServer=RelatedThreadRules.candidateSource("https://itest.5ch.io/test/read.cgi/android/"+(id+2)+"/",fiveSource);
  var other5chSub=RelatedThreadRules.candidateSource("https://mi.5ch.io/test/read.cgi/android/"+(id+3)+"/",fiveSource);
  var diffBoard=RelatedThreadRules.candidateSource("https://egg.5ch.io/test/read.cgi/news/"+(id+4)+"/",fiveSource);
  check(RelatedThreadRules.sameBoardSite(fiveSource,itestWithServer),"itest with server matches 5ch");
  check(RelatedThreadRules.sameBoardSite(fiveSource,itestNoServer),"itest without server matches 5ch");
  check(RelatedThreadRules.sameBoardSite(fiveSource,other5chSub),"different 5ch subdomain same board matches");
  check(!RelatedThreadRules.sameBoardSite(fiveSource,diffBoard),"different board rejected");

  System.out.println("PASS "+checks+" related thread rules");
 }
}
