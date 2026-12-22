package app.morphe.extension.chmate;

import android.app.*;
import android.content.*;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Html;
import java.lang.ref.WeakReference;
import android.view.View;
import android.view.ViewTreeObserver;
import android.widget.*;
import java.io.*;
import java.net.*;
import java.nio.charset.Charset;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.*;
import org.json.*;

/** Detects thread-end conditions and finds related next-thread candidates. */
public final class RelatedThreads {
    public static final String KEY="relatedNextThreadSearch";
    public static final String AUTO_ENABLED_KEY="autoNextThreadEnabled";
    public static final String AUTO_SEARCH_DAT_THREADS_KEY="autoSearchDatDroppedThreads";
    public static final String AUTO_LIMIT_SIGNAL_KEY="autoNextThreadLimitSignal";
    public static final String AUTO_STOPPER_SIGNAL_KEY="autoNextThreadStopperSignal";
    public static final String AUTO_CARRY_STOPPER_BODY_KEY="autoCarryStoppedPostBody";
    public static final String REPEAT_KEY="repeatNextThreadSearch";
    public static final String AUTO_MOVE_KEY="autoMoveToNextThreadCandidate";
    public static final String AUTO_URL_KEY="autoNextThreadUrlAfter950";
    public static final String AUTO_URL_THRESHOLD_KEY="autoNextThreadUrlThreshold";
    public static final String AUTO_URL_HOSTS_KEY="autoNextThreadUrlHosts";
    public static final int DEFAULT_URL_THRESHOLD=950;
    public static final String DEFAULT_URL_HOSTS="*";
    private static final String EXTRA_NATIVE_FALLBACK="haiagaru.nativeNextThreadFallback";
    private static final String PREFS="io.github.areteruhiro.chmate.haiagaru.ui-config";
    private static final ExecutorService IO=Executors.newSingleThreadExecutor();
    private static final Map<Object,Boolean> OPEN=Collections.synchronizedMap(new WeakHashMap<>());
    private static final Handler MAIN=new Handler(Looper.getMainLooper());
    private static final List<WeakReference<Object>> RESPONSE_FRAGMENTS=Collections.synchronizedList(new ArrayList<>());
    private static final Map<Object,BottomMonitor> BOTTOM_MONITORS=Collections.synchronizedMap(new WeakHashMap<>());
    private static final Set<String> handled=Collections.synchronizedSet(new LinkedHashSet<>());
    private static final Set<String> eligible=Collections.synchronizedSet(new LinkedHashSet<>());
    private static final Set<String> automaticSearches=Collections.synchronizedSet(new HashSet<>());
    private static final Set<String> automaticDialogs=Collections.synchronizedSet(new HashSet<>());
    private static final Set<String> DAT_DROPPED_THREADS=Collections.synchronizedSet(new HashSet<>());
    private static final Map<String,Long> lastRefreshSearch=Collections.synchronizedMap(new HashMap<>());
    private static final Map<String,Integer> SHITARABA_LIMITS=Collections.synchronizedMap(new HashMap<>());
    private static final Map<String,Long> SHITARABA_LIMIT_TIMES=Collections.synchronizedMap(new HashMap<>());
    private static final Set<String> SHITARABA_LIMIT_FETCHING=Collections.synchronizedSet(new HashSet<>());
    private static final Map<Object,WeakReference<Object>> PENDING_POSTING_ERRORS=Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<Activity,Long> HANDLED_POSTING_ERROR_DIALOGS=Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<Activity,String> POSTING_TARGETS=Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<String,CarriedPostBody> FAILED_STOPPER_BODIES=Collections.synchronizedMap(new HashMap<>());
    private static volatile CarriedPostBody PENDING_CARRIED_POST_BODY;
    private static final long CARRIED_POST_BODY_TTL_MS=10*60*1000L;
    private static final class CarriedPostBody{
        final String targetKey,text;final long createdAt;
        CarriedPostBody(String targetKey,String text){
            this.targetKey=targetKey;this.text=text;
            this.createdAt=android.os.SystemClock.elapsedRealtime();
        }
    }
    private RelatedThreads(){}
    public static void bindPostingTarget(Object owner,String target){
        Activity activity=Haiagaru.toolbarActivity(owner);
        if(activity==null||target==null)return;
        try{if(RelatedThreadRules.source(target)!=null)POSTING_TARGETS.put(activity,target);}
        catch(RuntimeException ignored){}
    }

    // 設定UIに自動検索と移動の設定を追加する。AIが書いたメッセージを意識するように
    // 追加機能は5Ch, BBS PINK, エッヂ, Shitarabaのみ。TESTとDebugはChmate_v226のみ。
    // いわゆる2ch互換掲示板でなら対応ができるかもしれないけど使っていないので未確認
    public static void addSettings(android.widget.LinearLayout root,Activity a){
        SharedPreferences preferences=a.getSharedPreferences(PREFS,0);
        android.widget.LinearLayout options=SettingsSection.add(root,"次スレ自動検索と移動","5ch、BBSPink、エッヂ、したらば掲示板の次スレ自動検索と移動の設定。",true);
        android.widget.Switch engine=new android.widget.Switch(a);engine.setText("次スレ自動検索と移動を使う");
        engine.setTag(SettingLinkEntry.KEY_TAG,AUTO_ENABLED_KEY);
        engine.setChecked(preferences.getBoolean(AUTO_ENABLED_KEY,false));options.addView(engine);
        addSettingDescription(options,a,"OFFにすると、下の設定はすべて無効になり、自動検索・自動移動を行いません。");
        android.widget.LinearLayout children=new android.widget.LinearLayout(a);children.setOrientation(android.widget.LinearLayout.VERTICAL);
        options.addView(children,new android.widget.LinearLayout.LayoutParams(-1,-2));
        List<android.widget.Switch> childSwitches=new ArrayList<>();List<TextView> childDescriptions=new ArrayList<>();
        List<EditText> childInputs=new ArrayList<>();
        android.widget.Switch limit=new android.widget.Switch(a);limit.setText("上限レス数");limit.setTag(SettingLinkEntry.KEY_TAG,AUTO_LIMIT_SIGNAL_KEY);limit.setChecked(preferences.getBoolean(AUTO_LIMIT_SIGNAL_KEY,true));children.addView(limit);childSwitches.add(limit);
        childDescriptions.add(addSettingDescription(children,a,"板に設定された最大レス数に達したことを検知して自動検索します。"));
        android.widget.Switch stopper=new android.widget.Switch(a);stopper.setText("スレスト");stopper.setTag(SettingLinkEntry.KEY_TAG,AUTO_STOPPER_SIGNAL_KEY);stopper.setChecked(preferences.getBoolean(AUTO_STOPPER_SIGNAL_KEY,true));children.addView(stopper);childSwitches.add(stopper);
        childDescriptions.add(addSettingDescription(children,a,"書き込み時のスレッドストッパーを検知して自動検索します。"));
        android.widget.Switch carryPostBody=new android.widget.Switch(a);carryPostBody.setText("レスを持越し");
        carryPostBody.setTag(SettingLinkEntry.KEY_TAG,AUTO_CARRY_STOPPER_BODY_KEY);
        carryPostBody.setChecked(preferences.getBoolean(AUTO_CARRY_STOPPER_BODY_KEY,false));
        children.addView(carryPostBody);childSwitches.add(carryPostBody);
        childDescriptions.add(addSettingDescription(children,a,"スレスト時に書き込めなかった本文を自動移動時に次スレに持ち越します。"));
        android.widget.Switch repeat=new android.widget.Switch(a);repeat.setText("毎回次スレを検知する");repeat.setTag(SettingLinkEntry.KEY_TAG,REPEAT_KEY);repeat.setChecked(preferences.getBoolean(REPEAT_KEY,false));children.addView(repeat);childSwitches.add(repeat);
        childDescriptions.add(addSettingDescription(children,a,"OFFでは同じスレで一度だけ自動検索をします。ONでは更新などで終了条件を検知するたびに自動検索します。"));
        android.widget.Switch autoMove=new android.widget.Switch(a);autoMove.setText("次スレ候補へ自動移動する");autoMove.setTag(SettingLinkEntry.KEY_TAG,AUTO_MOVE_KEY);autoMove.setChecked(preferences.getBoolean(AUTO_MOVE_KEY,true));children.addView(autoMove);childSwitches.add(autoMove);
        childDescriptions.add(addSettingDescription(children,a,"ONでは候補を表示して10秒後に最有力候補へ移動します。候補を選ぶと即時移動します。"));
        android.widget.Switch datThreads=new android.widget.Switch(a);datThreads.setText("DAT落ち");datThreads.setTag(SettingLinkEntry.KEY_TAG,AUTO_SEARCH_DAT_THREADS_KEY);datThreads.setChecked(preferences.getBoolean(AUTO_SEARCH_DAT_THREADS_KEY,true));children.addView(datThreads);childSwitches.add(datThreads);
        childDescriptions.add(addSettingDescription(children,a,"ONではDAT落ちしたスレでも自動検索を行います。OFFではDAT落ちスレでの自動検索を行いません。"));
        android.widget.Switch nextUrl=new android.widget.Switch(a);nextUrl.setText("指定レス以降のURLで自動検索");nextUrl.setTag(SettingLinkEntry.KEY_TAG,AUTO_URL_KEY);nextUrl.setChecked(preferences.getBoolean(AUTO_URL_KEY,false));children.addView(nextUrl);childSwitches.add(nextUrl);
        childDescriptions.add(addSettingDescription(children,a,"下の開始レス番号以降のレス本文にある同じ掲示板のURLを検知し、自動検索を始めます。"));
        childDescriptions.add(addSettingDescription(children,a,"開始レス番号（初期値 950）\n1〜10000の数字を指定します。指定したレス番号以降の本文からURLを探します。"));
        EditText urlThresholdInput=new EditText(a);
        urlThresholdInput.setTag(SettingLinkEntry.KEY_TAG,AUTO_URL_THRESHOLD_KEY);
        urlThresholdInput.setSingleLine(true);urlThresholdInput.setMaxLines(1);
        urlThresholdInput.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        urlThresholdInput.setText(Integer.toString(urlThreshold(preferences)));
        children.addView(urlThresholdInput,new android.widget.LinearLayout.LayoutParams(-1,-2));
        childInputs.add(urlThresholdInput);
        childDescriptions.add(addSettingDescription(children,a,
                "指定レス以降のURLで自動検索するホストURL（1行1ホスト）\n"
                +"指定レス以降のURLで自動検索を使うホストURLを1行ずつ記入します。\n"
                +"全ての板で使用する場合は * を記入してください。\n"
                +"例: *\nhttps://bbs.eddibb.cc\n*.5ch.io"));
        EditText urlHostsInput=new EditText(a);
        urlHostsInput.setTag(SettingLinkEntry.KEY_TAG,AUTO_URL_HOSTS_KEY);
        urlHostsInput.setSingleLine(false);urlHostsInput.setMinLines(4);urlHostsInput.setHorizontallyScrolling(false);
        urlHostsInput.setText(preferences.getString(AUTO_URL_HOSTS_KEY,DEFAULT_URL_HOSTS));
        children.addView(urlHostsInput,new android.widget.LinearLayout.LayoutParams(-1,-2));
        childInputs.add(urlHostsInput);
        limit.setOnCheckedChangeListener((v,on)->preferences.edit().putBoolean(AUTO_LIMIT_SIGNAL_KEY,on).apply());
        stopper.setOnCheckedChangeListener((v,on)->preferences.edit().putBoolean(AUTO_STOPPER_SIGNAL_KEY,on).apply());
        carryPostBody.setOnCheckedChangeListener((v,on)->{
            preferences.edit().putBoolean(AUTO_CARRY_STOPPER_BODY_KEY,on).apply();
            if(!on){FAILED_STOPPER_BODIES.clear();PENDING_CARRIED_POST_BODY=null;}
        });
        repeat.setOnCheckedChangeListener((v,on)->preferences.edit().putBoolean(REPEAT_KEY,on).apply());
        autoMove.setOnCheckedChangeListener((v,on)->preferences.edit().putBoolean(AUTO_MOVE_KEY,on).apply());
        datThreads.setOnCheckedChangeListener((v,on)->preferences.edit().putBoolean(AUTO_SEARCH_DAT_THREADS_KEY,on).apply());
        nextUrl.setOnCheckedChangeListener((v,on)->preferences.edit().putBoolean(AUTO_URL_KEY,on).apply());
        LiveSettings.watch(urlThresholdInput,()->{
            String raw=urlThresholdInput.getText().toString().trim();
            try{
                int value=Integer.parseInt(raw);
                if(value<1||value>10000)throw new NumberFormatException();
                urlThresholdInput.setError(null);
                preferences.edit().putInt(AUTO_URL_THRESHOLD_KEY,value).apply();
            }catch(NumberFormatException ignored){urlThresholdInput.setError("1〜10000");}
        });
        LiveSettings.watch(urlHostsInput,()->preferences.edit().putString(AUTO_URL_HOSTS_KEY,urlHostsInput.getText().toString()).apply());
        engine.setOnCheckedChangeListener((v,on)->{
            preferences.edit().putBoolean(AUTO_ENABLED_KEY,on).apply();eligible.clear();handled.clear();
            setAutoSettingsEnabled(on,children,childSwitches,childDescriptions,childInputs);
        });
        setAutoSettingsEnabled(engine.isChecked(),children,childSwitches,childDescriptions,childInputs);

        android.widget.Switch related=new android.widget.Switch(a);related.setText("エッヂの次スレ検索に関連スレ候補も表示");
        related.setTag(SettingLinkEntry.KEY_TAG,KEY);
        related.setChecked(preferences.getBoolean(KEY,false));
        SettingsProfiles.markExternalSetting(related,"row.relatedThreads.enabled",related.isChecked(),false,false,false);
        root.addView(related);
        related.setOnCheckedChangeListener((v,on)->{
            preferences.edit().putBoolean(KEY,on).apply();
            SettingsProfiles.observeRowValue("row.relatedThreads.enabled",on);
        });
        TextView note=new TextView(a);note.setText("次スレ検索を開くと、同じ板・7日以内に作成された新しいスレから、共通語を含む候補も探します。板一覧から元スレが消えている場合は「関連・次スレ候補」と表示します。候補は推測で、自動移動しません。");note.setTextSize(13);root.addView(note);
    }
    private static int urlThreshold(SharedPreferences preferences){
        if(preferences==null)return DEFAULT_URL_THRESHOLD;
        return RelatedThreadRules.urlSearchThreshold(preferences.getInt(AUTO_URL_THRESHOLD_KEY,DEFAULT_URL_THRESHOLD));
    }
    private static boolean urlHostAllowed(SharedPreferences preferences,RelatedThreadRules.Source source,String rawUrl){
        if(preferences==null||source==null)return false;
        return RelatedThreadRules.urlSearchHostAllowed(preferences.getString(AUTO_URL_HOSTS_KEY,DEFAULT_URL_HOSTS),source,rawUrl);
    }
    private static TextView addSettingDescription(android.widget.LinearLayout parent,Activity activity,String text){
        TextView note=new TextView(activity);note.setText(text);note.setTextSize(13);
        int horizontal=(int)(16*activity.getResources().getDisplayMetrics().density);
        note.setPadding(horizontal,0,horizontal,(int)(8*activity.getResources().getDisplayMetrics().density));
        parent.addView(note,new android.widget.LinearLayout.LayoutParams(-1,-2));return note;
    }
    private static void setAutoSettingsEnabled(boolean enabled,android.widget.LinearLayout container,List<android.widget.Switch> switches,List<TextView> descriptions,List<EditText> inputs){
        container.setEnabled(enabled);
        for(android.widget.Switch setting:switches){
            setting.setEnabled(enabled);setting.setClickable(enabled);setting.setFocusable(enabled);
            setting.setFocusableInTouchMode(enabled);setting.setAlpha(enabled?1f:.45f);
        }
        for(TextView description:descriptions){description.setEnabled(enabled);description.setAlpha(enabled?1f:.45f);}
        for(EditText input:inputs){
            input.setEnabled(enabled);input.setFocusable(enabled);
            input.setFocusableInTouchMode(enabled);input.setAlpha(enabled?1f:.45f);
        }
    }
    public static void onSearch(Object fragment){
        Activity a=Haiagaru.toolbarActivity(fragment);
        if(a==null||a.isFinishing()||OPEN.containsKey(fragment))return;
        try {
            Bundle args=(Bundle)fragment.getClass().getMethod("getArguments").invoke(fragment);
            if(args!=null&&args.getBoolean(EXTRA_NATIVE_FALLBACK,false))return;
            if(!a.getSharedPreferences(PREFS,0).getBoolean(KEY,false))return;
            if(args==null||args.getInt("actMode",0)!=1)return;
            String url=args.getString("relUrl"),title=args.getString(Intent.EXTRA_SUBJECT);
            RelatedThreadRules.Source source=RelatedThreadRules.source(url);
            if(source==null||!"https://bbs.eddibb.cc".equals(source.origin)||title==null||title.trim().isEmpty())return;
            OPEN.put(fragment,true);
            IO.execute(()->load(a,fragment,source,title));
        } catch(Exception e){android.util.Log.w("Haiagaru","Related search arguments unavailable",e);}
    }
    /** Register the 226 response pane and watch its native end marker. */
    public static void trackResponseFragment(Object fragment){
        if(fragment==null)return;
        android.util.Log.i("Haiagaru","Next-thread response hook: "+fragment.getClass().getName());
        try{
            View root=(View)fragment.getClass().getMethod("getView").invoke(fragment);
            if(root==null)return;
            root.post(()->trackResponseFragmentNow(fragment,root));
        }catch(Exception error){android.util.Log.w("Haiagaru","226 thread-end monitor scheduling unavailable",error);}
    }
    private static void trackResponseFragmentNow(Object fragment,View root){
        synchronized(RESPONSE_FRAGMENTS){
            RESPONSE_FRAGMENTS.removeIf(ref->ref.get()==null||ref.get()==fragment);
            RESPONSE_FRAGMENTS.add(new WeakReference<>(fragment));
            while(RESPONSE_FRAGMENTS.size()>32)RESPONSE_FRAGMENTS.remove(0);
        }
        try{
            RelatedThreadRules.Source source=RelatedThreadRules.source(responseUrl(fragment));
            Activity activity=Haiagaru.toolbarActivity(fragment);
            android.content.SharedPreferences prefs=activity==null?null:activity.getSharedPreferences(PREFS,0);
            boolean watchLimit=prefs!=null&&prefs.getBoolean(AUTO_ENABLED_KEY,false)
                    &&(prefs.getBoolean(AUTO_LIMIT_SIGNAL_KEY,true)||prefs.getBoolean(AUTO_URL_KEY,false));
            if(watchLimit&&source!=null&&source.shitaraba)ensureShitarabaLimit(source,fragment);
            View list=FilterPosition.findListForBinding(root);
            if(list==null){
                android.util.Log.w("Haiagaru","Next-thread response hook found no ListView/RecyclerView");
                removeBottomMonitor(fragment);return;
            }
            if(!watchLimit){
                android.util.Log.i("Haiagaru","Next-thread response monitor disabled by settings");
                removeBottomMonitor(fragment);return;
            }
            android.util.Log.i("Haiagaru","Next-thread response monitor attached: "+list.getClass().getName());
            synchronized(BOTTOM_MONITORS){
                BottomMonitor old=BOTTOM_MONITORS.get(fragment);
                if(old!=null&&old.list==list&&!old.closed)old.schedule();
                else{
                    if(old!=null)old.close();
                    BottomMonitor monitor=new BottomMonitor(fragment,list);
                    BOTTOM_MONITORS.put(fragment,monitor);
                    monitor.install();
                }
            }
            MAIN.postDelayed(()->{
                try{
                    RelatedThreadRules.Source currentSource=RelatedThreadRules.source(responseUrl(fragment));
                    if(currentSource!=null&&eligible.contains(currentSource.board+"/"+currentSource.id))searchWhenVisible(fragment,12);
                }catch(Exception ignored){}
            },250);
        }catch(Exception error){android.util.Log.w("Haiagaru","226 thread-end monitor unavailable",error);}
    }
    public static void resumeResponseFragment(Object fragment){
        if(fragment==null)return;
        Activity activity=Haiagaru.toolbarActivity(fragment);
        android.content.SharedPreferences prefs=activity==null?null:activity.getSharedPreferences(PREFS,0);
        boolean watchLimit=prefs!=null&&prefs.getBoolean(AUTO_ENABLED_KEY,false)
                &&(prefs.getBoolean(AUTO_LIMIT_SIGNAL_KEY,true)||prefs.getBoolean(AUTO_URL_KEY,false));
        if(!watchLimit){removeBottomMonitor(fragment);return;}
        synchronized(BOTTOM_MONITORS){
            BottomMonitor monitor=BOTTOM_MONITORS.get(fragment);
            if(monitor!=null&&monitor.endDetected)return;
            if(monitor!=null&&!monitor.closed){monitor.schedule();return;}
        }
        trackResponseFragment(fragment);
    }
    private static void removeBottomMonitor(Object fragment){
        synchronized(BOTTOM_MONITORS){
            BottomMonitor monitor=BOTTOM_MONITORS.remove(fragment);
            if(monitor!=null)monitor.close();
        }
    }
    private static final class BottomMonitor implements ViewTreeObserver.OnGlobalLayoutListener,View.OnAttachStateChangeListener{
        final WeakReference<Object> fragment;
        final View list;
        boolean closed;
        boolean endDetected;
        boolean diagnosticScanLogged;
        final Runnable check=this::checkAtBottom;
        BottomMonitor(Object fragment,View list){this.fragment=new WeakReference<>(fragment);this.list=list;}
        void install(){
            ViewTreeObserver observer=list.getViewTreeObserver();
            if(observer.isAlive())observer.addOnGlobalLayoutListener(this);
            list.addOnAttachStateChangeListener(this);schedule();
        }
        void schedule(){schedule(250);}
        void schedule(long delayMs){if(closed)return;MAIN.removeCallbacks(check);MAIN.postDelayed(check,delayMs);}
        @Override public void onGlobalLayout(){schedule();}
        void checkAtBottom(){
            if(closed)return;
            Object owner=fragment.get();if(owner==null)return;
            if(!list.isShown()){schedule(1000);return;}
            try{
                Activity activity=Haiagaru.toolbarActivity(owner);
                if(activity==null||activity.isFinishing()||activity.isDestroyed()
                        ||!(Boolean)owner.getClass().getMethod("isResumed").invoke(owner)
                        ||!(Boolean)owner.getClass().getMethod("isVisible").invoke(owner)){
                    schedule(1000);return;
                }
                Object adapter=call(list,"getAdapter",new Class<?>[0]);
                if(adapter==null){schedule(1000);return;}
                boolean legacy=list instanceof android.widget.ListView;
                int count=((Number)call(adapter,legacy?"getCount":"getItemCount",new Class<?>[0])).intValue();
                if(count<=0){schedule(1000);return;}
                java.lang.reflect.Method item=legacy?adapter.getClass().getMethod("getItem",int.class):findResponseItem(adapter);
                item.setAccessible(true);
                String rawUrl=responseUrl(owner);
                RelatedThreadRules.Source source=RelatedThreadRules.source(rawUrl);
                SharedPreferences prefs=activity.getSharedPreferences(PREFS,0);
                int threshold=urlThreshold(prefs);
                boolean watchUrl=prefs.getBoolean(AUTO_ENABLED_KEY,false)
                        &&prefs.getBoolean(AUTO_URL_KEY,false)
                        &&urlHostAllowed(prefs,source,rawUrl);
                Object newestId=null,newestNumber=null;String newestType=null;boolean haveNewest=false;
                for(int i=count-1;i>=0;i--){
                    Object response=responseModel(item.invoke(adapter,i));
                    if(response==null)continue;
                    Object id=ResponseArchiveEntry.field(response,"j");
                    Object number=responseNumber(response);
                    if(!haveNewest){newestId=id;newestNumber=number;newestType=response.getClass().getName();haveNewest=true;}
                    if(!watchUrl)break;
                    if(number instanceof Number&&((Number)number).intValue()<threshold)break;
                    if(tryOpenNextThreadUrl(activity,owner,source,response,number,threshold,rawUrl)){
                        endDetected=true;close();
                        return;
                    }
                }
                if(!haveNewest){
                    if(!diagnosticScanLogged)android.util.Log.w("Haiagaru","Next-thread list has no recognized native response rows: "+adapter.getClass().getName());
                    schedule(1000);return;
                }
                boolean overflow=prefs.getBoolean(AUTO_LIMIT_SIGNAL_KEY,true)
                        &&isThreadLimitReached(source,newestId,newestNumber);
                if(!diagnosticScanLogged){
                    android.util.Log.i("Haiagaru","Next-thread list scan ready: adapter="+adapter.getClass().getName()
                            +", rows="+count+", newestType="+newestType
                            +", newestNo="+newestNumber+", sourceValid="+(source!=null)
                            +", limit="+prefs.getBoolean(AUTO_LIMIT_SIGNAL_KEY,true)
                            +", url="+prefs.getBoolean(AUTO_URL_KEY,false));
                    diagnosticScanLogged=true;
                }
                if(overflow){
                    endDetected=true;
                    close();
                    boolean ready=recordEndSignal(owner,AUTO_LIMIT_SIGNAL_KEY);
                    String detected=source!=null&&source.shitaraba
                            ?"したらば上限到達（上限="+SHITARABA_LIMITS.getOrDefault(source.board,0)+", レス="+newestNumber+"）"
                            :"1000レス到達（ID="+newestId+", レス="+newestNumber+"）";
                    toastTest(activity,detected+(ready?"・次スレ検索開始":"・検索停止: "+endSignalBlockReason(activity,owner,AUTO_LIMIT_SIGNAL_KEY,source)));
                    if(ready)searchFromFragment(owner,true);
                }
            }catch(Exception error){
                android.util.Log.w("Haiagaru","Response thread-end check unavailable",error);
                schedule(1000);
            }
        }
        @Override public void onViewAttachedToWindow(View view){schedule();}
        @Override public void onViewDetachedFromWindow(View view){close();}
        void close(){
            if(closed)return;closed=true;MAIN.removeCallbacks(check);
            ViewTreeObserver observer=list.getViewTreeObserver();
            if(observer.isAlive())observer.removeOnGlobalLayoutListener(this);
            list.removeOnAttachStateChangeListener(this);
        }
    }
    private static Object call(Object target,String name,Class<?>[] parameterTypes,Object... arguments)throws Exception{
        java.lang.reflect.Method method=target.getClass().getMethod(name,parameterTypes);
        method.setAccessible(true);
        return method.invoke(target,arguments);
    }
    private static boolean tryOpenNextThreadUrl(Activity activity,Object fragment,RelatedThreadRules.Source current,Object response,Object number,int threshold,String rawUrl){
        if(activity==null||current==null||number==null)return false;
        try{
            SharedPreferences prefs=activity.getSharedPreferences(PREFS,0);
            if(!prefs.getBoolean(AUTO_ENABLED_KEY,false)
                    ||!prefs.getBoolean(AUTO_URL_KEY,false)
                    ||((Number)number).intValue()<threshold
                    ||!urlHostAllowed(prefs,current,rawUrl))return false;
            Object rawBody=responseBody(response);
            String body=rawBody instanceof CharSequence?rawBody.toString():null;
            if(body==null||!body.contains("http"))return false;
            String searchable=body+" "+Html.fromHtml(body,Html.FROM_HTML_MODE_LEGACY).toString();
            Matcher matcher=Pattern.compile("https?://[A-Za-z0-9\\-._~:/?#\\[\\]@!$&'()*+,;=%]+").matcher(searchable);
            while(matcher.find()){
                String candidate=matcher.group().replaceAll("[.,)\\]】>」』、。]+$","");
                RelatedThreadRules.Source next=RelatedThreadRules.candidateSource(candidate,current);
                if(next==null||next.id<=current.id||!RelatedThreadRules.sameBoardSite(current,next))continue;
                String key=current.board+"/"+current.id;
                eligible.add(key);
                android.util.Log.i("Haiagaru","Next-thread URL detected in response "+number);
                toastTest(activity,"次スレURL検知（レス"+number+"）");
                WeakReference<Object> owner=new WeakReference<>(fragment);
                IO.execute(()->{
                    String title="";
                    try{title=subjectTitle(fetch(current),next.id);}
                    catch(Exception error){android.util.Log.w("Haiagaru","Next-thread URL target title unavailable",error);}
                    final String candidateTitle=title==null||title.trim().isEmpty()?"レス内で検知した次スレURL":title;
                    RelatedThreadRules.Row row=new RelatedThreadRules.Row(next.id,candidateTitle,100,0);
                    activity.runOnUiThread(()->{
                        Object currentFragment=owner.get();
                        if(currentFragment==null||activity.isFinishing()||activity.isDestroyed()
                                ||Haiagaru.toolbarActivity(currentFragment)!=activity)return;
                        showAutomaticDialog(activity,currentFragment,current,candidateTitle,Collections.singletonList(row));
                    });
                });
                return true;
            }
        }catch(Exception error){android.util.Log.w("Haiagaru","Threshold next-thread URL detection failed",error);}
        return false;
    }
    private static boolean recordEndSignal(Object fragment,String signalKey){
        try{
            Activity activity=Haiagaru.toolbarActivity(fragment);
            if(activity==null||!activity.getSharedPreferences(PREFS,0).getBoolean(AUTO_ENABLED_KEY,false)
                    ||!activity.getSharedPreferences(PREFS,0).getBoolean(signalKey,true))return false;
            RelatedThreadRules.Source source=RelatedThreadRules.source(responseUrl(fragment));
            if(source==null)return false;
            String key=source.board+"/"+source.id;
            if(isDatDroppedThread(fragment,key)
                    &&!activity.getSharedPreferences(PREFS,0).getBoolean(AUTO_SEARCH_DAT_THREADS_KEY,true))return false;
            // Any single confirmed end signal is sufficient on every supported board.
            eligible.add(key);return true;
        }catch(Exception error){android.util.Log.w("Haiagaru","Thread-end signal context unavailable",error);return false;}
    }
    private static String endSignalBlockReason(Activity activity,Object fragment,String signalKey,RelatedThreadRules.Source source){
        if(activity==null)return "スレ画面を取得できません";
        android.content.SharedPreferences prefs=activity.getSharedPreferences(PREFS,0);
        if(!prefs.getBoolean(AUTO_ENABLED_KEY,false))return "次スレ自動移動がOFF";
        if(!prefs.getBoolean(signalKey,true))return signalKey.equals(AUTO_LIMIT_SIGNAL_KEY)?"上限レス数がOFF":"スレストがOFF";
        if(source!=null&&isDatDroppedThread(fragment,source.board+"/"+source.id)
                &&!prefs.getBoolean(AUTO_SEARCH_DAT_THREADS_KEY,true))return "DAT落ちがOFF";
        return "条件を確認してください";
    }
    private static boolean isDatDroppedThread(Object fragment,String key){
        if(key!=null&&DAT_DROPPED_THREADS.contains(key))return true;
        if(fragment==null)return false;
        try{
            java.lang.reflect.Field field=fragment.getClass().getDeclaredField("aa");field.setAccessible(true);
            Object title=field.get(fragment);
            if(title!=null&&title.toString().toLowerCase(Locale.ROOT).contains("dat落ち"))return true;
        }catch(Exception ignored){}
        return false;
    }
    private static java.lang.reflect.Method findResponseItem(Object adapter)throws Exception{
        for(java.lang.reflect.Method method:adapter.getClass().getDeclaredMethods()){
            if(method.getParameterTypes().length!=1||method.getParameterTypes()[0]!=int.class
                    ||method.getReturnType().isPrimitive()||method.getReturnType()==Object.class)continue;
            String type=method.getReturnType().getName();
            if(isNativeResponseType(type))return method;
            for(Class<?> rowType=method.getReturnType();rowType!=null;rowType=rowType.getSuperclass())
                for(java.lang.reflect.Field field:rowType.getDeclaredFields())
                    if(isNativeResponseType(field.getType().getName()))return method;
        }
        throw new IllegalStateException("Native response-list item accessor missing");
    }
    private static boolean isNativeResponseType(String type){
        return "o.processAdDisplayErrorPostbackForUserError".equals(type)
                ||"o.BouncyCastleSocketAdapterCompanion".equals(type)
                ||"o.KeJ11".equals(type);
    }
    private static Object responseModel(Object row)throws Exception{
        if(row==null)return null;
        if(isNativeResponseType(row.getClass().getName()))return row;
        for(Class<?> type=row.getClass();type!=null;type=type.getSuperclass()){
            for(java.lang.reflect.Field field:type.getDeclaredFields()){
                if(!isNativeResponseType(field.getType().getName()))continue;
                field.setAccessible(true);return field.get(row);
            }
        }
        return null;
    }
    private static Object firstResponseField(Object response,String... names){
        if(response==null)return null;
        for(String name:names)try{
            Object value=ResponseArchiveEntry.field(response,name);
            if(value!=null)return value;
        }catch(ReflectiveOperationException ignored){}
        return null;
    }
    private static Object responseNumber(Object response){
        if(response==null)return null;
        String type=response.getClass().getName();
        if("o.processAdDisplayErrorPostbackForUserError".equals(type)||"o.KeJ11".equals(type))
            return firstResponseField(response,"o");
        if("o.BouncyCastleSocketAdapterCompanion".equals(type))return firstResponseField(response,"l");
        return firstResponseField(response,"l","o","p");
    }
    private static Object responseBody(Object response){
        if(response==null)return null;
        String type=response.getClass().getName();
        if("o.processAdDisplayErrorPostbackForUserError".equals(type))return firstResponseField(response,"c");
        if("o.BouncyCastleSocketAdapterCompanion".equals(type))return firstResponseField(response,"d");
        if("o.KeJ11".equals(type))return firstResponseField(response,"h");
        return firstResponseField(response,"d","h","c");
    }
    private static boolean isThreadLimitReached(RelatedThreadRules.Source source,Object id,Object number){
        if(source==null||!(number instanceof Number))return false;
        int responseNumber=((Number)number).intValue();
        if(source.shitaraba){
            Integer limit=SHITARABA_LIMITS.get(source.board);
            Long fetchedAt=SHITARABA_LIMIT_TIMES.get(source.board);
            if(fetchedAt==null||System.currentTimeMillis()-fetchedAt>6*60*60*1000L)return false;
            return limit!=null&&limit>0&&responseNumber>=limit;
        }
        return "OVER1000".equals(id)||responseNumber>=1000;
    }
    private static void ensureShitarabaLimit(RelatedThreadRules.Source source,Object fragment){
        if(source==null||!source.shitaraba)return;
        Long fetchedAt=SHITARABA_LIMIT_TIMES.get(source.board);
        if(SHITARABA_LIMITS.containsKey(source.board)&&fetchedAt!=null&&System.currentTimeMillis()-fetchedAt<=6*60*60*1000L)return;
        synchronized(SHITARABA_LIMIT_FETCHING){if(!SHITARABA_LIMIT_FETCHING.add(source.board))return;}
        WeakReference<Object> owner=new WeakReference<>(fragment);
        IO.execute(()->{
            Integer limit=null;
            try{limit=fetchShitarabaLimit(source);}catch(Exception error){android.util.Log.w("Haiagaru","Shitaraba maximum response setting unavailable",error);}
            finally{SHITARABA_LIMIT_FETCHING.remove(source.board);}
            if(limit==null)return;
            SHITARABA_LIMITS.put(source.board,limit);
            SHITARABA_LIMIT_TIMES.put(source.board,System.currentTimeMillis());
            MAIN.post(()->{
                Object current=owner.get();
                BottomMonitor monitor=current==null?null:BOTTOM_MONITORS.get(current);
                if(monitor!=null)monitor.schedule();
                if(current!=null)markOverflowEligible(current);
            });
        });
    }
    private static Integer fetchShitarabaLimit(RelatedThreadRules.Source source)throws Exception{
        String endpoint="https://jbbs.shitaraba.net/bbs/api/setting.cgi/"+source.board+"/";
        HttpURLConnection connection=(HttpURLConnection)new URL(endpoint).openConnection();
        connection.setConnectTimeout(10000);connection.setReadTimeout(15000);connection.setInstanceFollowRedirects(true);
        try{
            if(connection.getResponseCode()!=200)throw new IOException("HTTP "+connection.getResponseCode());
            try(InputStream input=connection.getInputStream();ByteArrayOutputStream output=new ByteArrayOutputStream()){
                byte[] buffer=new byte[2048];int count;
                while((count=input.read(buffer))!=-1){if(output.size()+count>256*1024)throw new IOException("Setting response too large");output.write(buffer,0,count);}
                String body=new String(output.toByteArray(),Charset.forName("EUC-JP"));
                Matcher setting=Pattern.compile("(?m)^BBS_THREAD_STOP\\s*=\\s*(\\d+)\\s*$").matcher(body);
                if(!setting.find())throw new IOException("BBS_THREAD_STOP missing");
                int limit=Integer.parseInt(setting.group(1));
                if(limit<1||limit>10000)throw new IOException("Invalid BBS_THREAD_STOP");
                return limit;
            }
        }finally{connection.disconnect();}
    }
    private static Object visibleResponse(){
        synchronized(RESPONSE_FRAGMENTS){
            for(int i=RESPONSE_FRAGMENTS.size()-1;i>=0;i--){
                Object fragment=RESPONSE_FRAGMENTS.get(i).get();
                if(fragment==null){RESPONSE_FRAGMENTS.remove(i);continue;}
                try{
                    if((Boolean)fragment.getClass().getMethod("isResumed").invoke(fragment)
                            &&(Boolean)fragment.getClass().getMethod("isVisible").invoke(fragment)){
                        View root=(View)fragment.getClass().getMethod("getView").invoke(fragment);
                        if(root!=null&&root.isShown())return fragment;
                    }
                }catch(Exception ignored){}
            }
        }
        return null;
    }
    /** Called after ChMate constructs its explicit 226 DAT-drop error row. */
    public static void onNativeDatDrop(Context context){
        if(context==null)return;
        MAIN.post(()->{
            Object fragment=visibleResponse();
            if(fragment==null){toastTest(context,"DAT落ち検知: hook到達・表示中スレなし");return;}
            RelatedThreadRules.Source source=null;
            try{source=RelatedThreadRules.source(responseUrl(fragment));}catch(Exception ignored){}
            if(source==null){toastTest(context,"DAT落ち検知: hook到達・スレURL判定不可");return;}
            DAT_DROPPED_THREADS.add(source.board+"/"+source.id);
            toastTest(context,"DAT落ち状態を記録: "+(source.origin.contains("eddibb.cc")?"エッヂ":"他板")+"・DAT落ち単独では検索しない");
        });
    }
    /** Observe a native inline post error; Edge's error UI differs from 5ch's stopper text. */
    public static void onPostingError(Object owner,CharSequence message){
        onPostingError(owner,message,true);
    }
    static void onBackgroundPostingError(Object owner,CharSequence message){
        onPostingError(owner,message,false);
    }
    private static void onPostingError(Object owner,CharSequence message,boolean searchAfterDetection){
        if(message==null||message.toString().trim().isEmpty())return;
        String normalized=java.text.Normalizer.normalize(message.toString(),java.text.Normalizer.Form.NFKC).replaceAll("\\s+","");
        if(containsStopperMarker(normalized)){
            toastPostingError(owner,"スレッドストッパーを検知（インライン）");
        }
        Object fragment=responseForOwner(owner);
        if(fragment==null){toastPostingError(owner,"書き込みエラー検知: hook到達・表示中スレなし");return;}
        try{
            RelatedThreadRules.Source source=RelatedThreadRules.source(responseUrl(fragment));
            if(source==null){toastPostingError(owner,"書き込みエラー検知: hook到達・スレURL判定不可");return;}
            if(isDatDropMessage(normalized))DAT_DROPPED_THREADS.add(source.board+"/"+source.id);
            boolean edge="https://bbs.eddibb.cc".equals(source.origin);
            boolean shitaraba=source.shitaraba;
            boolean stopperText=containsStopperMarker(normalized)||isDatDropMessage(normalized);
            boolean edgeEndText=normalized.contains("書き込めません")||normalized.contains("書き込みできません")
                    ||normalized.contains("スレッドがありません")||normalized.contains("スレッドはありません")
                    ||containsStopperMarker(normalized)
                    ||isDatDropMessage(normalized)
                    ||(shitaraba&&(normalized.contains("最大レス数")||normalized.contains("最大レス")||normalized.contains("これ以上書き込め")));
            if(!((edge||shitaraba)?edgeEndText:stopperText)){
                String sample=message.toString().replaceAll("\\s+"," ").trim();
                if(sample.length()>36)sample=sample.substring(0,36)+"…";
                toastPostingError(owner,"書き込みエラー検知: hook到達・終了条件外「"+sample+"」");return;
            }
            String signalKey=postingErrorSignal(normalized);
            if(signalKey==null){toastPostingError(owner,"書き込みエラー検知: hook到達・終了条件外");return;}
            boolean ready=recordEndSignal(fragment,signalKey);
            if(ready&&AUTO_STOPPER_SIGNAL_KEY.equals(signalKey)&&!isDatDropMessage(normalized))rememberStoppedPostBody(owner,source);
            toastPostingError(owner,"書き込みエラー検知: "+(signalKey.equals(AUTO_LIMIT_SIGNAL_KEY)?"上限レス数":"スレッドストッパー")
                    +(ready?"・エラー画面を閉じて検索":"・設定OFFまたはDAT落ち対象外"));
            if(ready&&searchAfterDetection){
                Activity ownerActivity=Haiagaru.toolbarActivity(owner);
                WeakReference<Object> targetRef=new WeakReference<>(fragment);
                MAIN.postDelayed(()->{
                    if(ownerActivity!=null){
                        if(PENDING_POSTING_ERRORS.containsKey(ownerActivity))return;
                        Long handledAt=HANDLED_POSTING_ERROR_DIALOGS.get(ownerActivity);
                        if(handledAt!=null&&android.os.SystemClock.elapsedRealtime()-handledAt<2000L)return;
                        finishPostingEditorActivity(ownerActivity);
                    }
                    Object current=targetRef.get();
                    if(current!=null)MAIN.postDelayed(()->searchWhenVisible(current,20),400);
                },450);
            }
        }catch(Exception error){android.util.Log.w("Haiagaru","Post-error next-thread context unavailable",error);toastPostingError(owner,"書き込みエラー検知: hook到達・スレ判定失敗");}
    }
    /** Observe the native post-result callback before ChMate routes its message into Compose UI state. */
    public static void onPostingErrorCallback(Object callback,Object result){
        if(callback==null||result==null)return;
        Object fragment=null;
        try{
            for(java.lang.reflect.Field field:callback.getClass().getDeclaredFields()){
                if(!field.getType().getName().equals("jp.syoboi.a2chMate.feature.resedit.ResEditFragment"))continue;
                field.setAccessible(true);fragment=field.get(callback);break;
            }
        }catch(Exception error){android.util.Log.w("Haiagaru","Post-result fragment lookup failed",error);}
        if(fragment==null)return;
        String message=null;
        if(result instanceof Throwable){
            Throwable error=(Throwable)result;
            message=error.getMessage();if(message==null)message=error.toString();
        }else{
            for(java.lang.reflect.Field field:result.getClass().getDeclaredFields()){
                if(field.getType()!=String.class)continue;
                try{
                    field.setAccessible(true);Object value=field.get(result);
                    if(value instanceof String){
                        String candidate=(String)value;
                        String normalized=java.text.Normalizer.normalize(candidate,java.text.Normalizer.Form.NFKC)
                                .replaceAll("\\s+","");
                        if(postingErrorSignal(normalized)!=null){message=candidate;break;}
                    }
                }catch(Exception ignored){}
            }
        }
        if(message!=null){
            String normalized=java.text.Normalizer.normalize(message,java.text.Normalizer.Form.NFKC).replaceAll("\\s+","");
            if(postingErrorSignal(normalized)!=null)onPostingError(fragment,message);
        }
    }
    // スレストで書き込めなかった時の処理がずらずら
    private static void rememberStoppedPostBody(Object editor,RelatedThreadRules.Source source){
        Activity activity=Haiagaru.toolbarActivity(editor);
        if(activity==null||!activity.getSharedPreferences(PREFS,0).getBoolean(AUTO_CARRY_STOPPER_BODY_KEY,false))return;
        try{
            Object value=editor.getClass().getMethod("haiagaruStockPostBody").invoke(editor);
            String body=value==null?"":value.toString();
            String sourceKey=source.board+"/"+source.id;
            if(body.trim().isEmpty())FAILED_STOPPER_BODIES.remove(sourceKey);
            else FAILED_STOPPER_BODIES.put(sourceKey,new CarriedPostBody(null,body));
        }catch(Exception error){android.util.Log.w("Haiagaru","Could not capture stopped post body",error);}
    }
    private static void stageStoppedPostBody(Activity activity,RelatedThreadRules.Source source,RelatedThreadRules.Row row){
        PENDING_CARRIED_POST_BODY=null;
        if(activity==null||source==null||row==null
                ||!activity.getSharedPreferences(PREFS,0).getBoolean(AUTO_CARRY_STOPPER_BODY_KEY,false))return;
        String sourceKey=source.board+"/"+source.id;
        CarriedPostBody failed=FAILED_STOPPER_BODIES.remove(sourceKey);
        if(failed==null||android.os.SystemClock.elapsedRealtime()-failed.createdAt>CARRIED_POST_BODY_TTL_MS)return;
        PENDING_CARRIED_POST_BODY=new CarriedPostBody(source.board+"/"+row.id,failed.text);
    }
    /** Fill the next thread's native post editor once, after its views and thread context are ready. */
    public static void onPostingEditorResumed(Object editor){
        CarriedPostBody pending=PENDING_CARRIED_POST_BODY;
        if(editor==null||pending==null)return;
        MAIN.postDelayed(()->{
            if(PENDING_CARRIED_POST_BODY!=pending)return;
            Activity activity=Haiagaru.toolbarActivity(editor);
            if(activity==null||activity.isFinishing()||activity.isDestroyed())return;
            if(android.os.SystemClock.elapsedRealtime()-pending.createdAt>CARRIED_POST_BODY_TTL_MS){
                PENDING_CARRIED_POST_BODY=null;return;
            }
            if(!activity.getSharedPreferences(PREFS,0).getBoolean(AUTO_CARRY_STOPPER_BODY_KEY,false)){
                PENDING_CARRIED_POST_BODY=null;return;
            }
            try{
                Object response=responseForOwner(editor);
                RelatedThreadRules.Source current=response==null?null:RelatedThreadRules.source(responseUrl(response));
                if(current==null||!pending.targetKey.equals(current.board+"/"+current.id))return;
                Object currentValue=editor.getClass().getMethod("haiagaruStockPostBody").invoke(editor);
                String currentBody=currentValue==null?"":currentValue.toString();
                if(!currentBody.trim().isEmpty()&&!currentBody.equals(pending.text)){
                    PENDING_CARRIED_POST_BODY=null;
                    Toast.makeText(activity,"次スレに既存の本文があるため、持越し本文は入力しませんでした",Toast.LENGTH_LONG).show();
                    return;
                }
                editor.getClass().getMethod("haiagaruSetStockPostBody",String.class).invoke(editor,pending.text);
                PENDING_CARRIED_POST_BODY=null;
                Toast.makeText(activity,"書き込み本文を次スレに持ち越しました",Toast.LENGTH_LONG).show();
            }catch(Exception error){android.util.Log.w("Haiagaru","Could not restore stopped post body",error);}
        },350);
    }
    private static void toastPostingError(Object owner,String message){
        Activity activity=Haiagaru.toolbarActivity(owner);
        if(activity!=null&&!activity.isFinishing()&&!activity.isDestroyed())toastTest(activity,message);
        else toastTest(message);
    }
    private static Object responseForOwner(Object owner){
        Activity activity=Haiagaru.toolbarActivity(owner);
        if(activity==null)return visibleResponse();
        Object bound=responseForTarget(POSTING_TARGETS.get(activity));
        if(bound!=null)return bound;
        synchronized(RESPONSE_FRAGMENTS){
            for(int i=RESPONSE_FRAGMENTS.size()-1;i>=0;i--){
                Object fragment=RESPONSE_FRAGMENTS.get(i).get();
                if(fragment==null){RESPONSE_FRAGMENTS.remove(i);continue;}
                try{if(Haiagaru.toolbarActivity(fragment)==activity)return fragment;}catch(Exception ignored){}
            }
        }
        return visibleResponse();
    }
    private static Object responseForTarget(String target){
        RelatedThreadRules.Source expected=RelatedThreadRules.source(target);
        if(expected==null)return null;
        synchronized(RESPONSE_FRAGMENTS){
            for(int i=RESPONSE_FRAGMENTS.size()-1;i>=0;i--){
                Object fragment=RESPONSE_FRAGMENTS.get(i).get();
                if(fragment==null){RESPONSE_FRAGMENTS.remove(i);continue;}
                try{
                    RelatedThreadRules.Source current=RelatedThreadRules.source(responseUrl(fragment));
                    if(current!=null&&current.id==expected.id&&current.board.equals(expected.board))return fragment;
                }catch(Exception ignored){}
            }
        }
        return null;
    }

    // ToastTest 不要になったら削除してもいいけど、デバッグ用に残しておく
    private static void toastTest(Context context,String message){
        if(context==null)return;
        MAIN.post(()->Toast.makeText(context.getApplicationContext(),"メッセージ: "+message,Toast.LENGTH_LONG).show());
    }
    private static void toastTest(String message){
        synchronized(RESPONSE_FRAGMENTS){
            for(int i=RESPONSE_FRAGMENTS.size()-1;i>=0;i--){
                Object fragment=RESPONSE_FRAGMENTS.get(i).get();
                if(fragment==null)continue;
                Activity activity=Haiagaru.toolbarActivity(fragment);
                if(activity!=null&&!activity.isFinishing()&&!activity.isDestroyed()){
                    toastTest(activity,message);return;
                }
            }
        }
    }
    /** A native thread-stopper rejection is another reliable indication that the thread ended. */
    public static void onThreadStopperMessage(CharSequence message){
        if(message==null)return;
        String text=java.text.Normalizer.normalize(message.toString(),java.text.Normalizer.Form.NFKC).replaceAll("\\s+","");
        boolean stopper=text.contains("スレッドストッパー")||text.contains("スレスト")||text.contains("ストッパー")
                ||isShitarabaStopperMessage(text);
        if(!stopper||!(text.contains("書き込めません")||text.contains("書き込みできません")||text.contains("書けません")
                ||isShitarabaStopperMessage(text)))return;
        Object fragment=responseForPostingError(message);if(fragment==null){toastTest("書き込みエラー検知: ストッパーあり・対象スレなし");return;}
        try{
            boolean ready=recordEndSignal(fragment,AUTO_STOPPER_SIGNAL_KEY);
            toastTest("書き込みエラー検知: ストッパーあり"+(ready?"・次スレ検索開始":"・追加条件待ち"));
            if(ready)searchWhenVisible(fragment,12);
        }catch(Exception error){android.util.Log.w("Haiagaru","Thread-stopper next-thread context unavailable",error);}
    }
    /** Remove server-side clipboard JavaScript from native error text and search after dismissal. */
    public static CharSequence preparePostingErrorDialog(Object dialog,CharSequence message){
        if(message==null)return null;
        CharSequence cleaned=removeInquiryCopyScript(message);
        String text=java.text.Normalizer.normalize(cleaned.toString(),java.text.Normalizer.Form.NFKC)
                .toLowerCase(Locale.ROOT).replaceAll("\\s+","");
        if(containsStopperMarker(text)){
            Activity activity=dialogActivity(dialog);
            if(activity!=null)toastTest(activity,"スレッドストッパーを検知（ダイアログ）");
            else toastTest("スレッドストッパーを検知（ダイアログ）");
        }
        Object fragment=responseForPostingError(dialog,message);
        if(isDatDropMessage(text)){
            markDatDropped(fragment);
        }
        String signalKey=postingErrorSignal(text);
        if(signalKey==null)return cleaned;
        if(fragment==null||!recordEndSignal(fragment,signalKey))return cleaned;
        if(dialog!=null){Object owner=dialogActivity(dialog);PENDING_POSTING_ERRORS.put(owner==null?dialog:owner,new WeakReference<>(fragment));}
        toastTest("スレ終了エラーを検知: エラー画面を閉じた後に検索");
        return cleaned;
    }
    /** Automatically cancel/close the posting-error dialog, close the editor, and search. */
    public static void onPostingErrorDialogShown(Dialog dialog){
        if(dialog==null)return;
        Activity activity=dialogActivity(dialog);
        WeakReference<Object> found=activity==null?null:PENDING_POSTING_ERRORS.remove(activity);
        final WeakReference<Object> response=found!=null?found:PENDING_POSTING_ERRORS.remove(dialog);
        // The text hook receives the Builder, while show() returns the Dialog.
        if(response==null)return;
        if(activity!=null)HANDLED_POSTING_ERROR_DIALOGS.put(activity,android.os.SystemClock.elapsedRealtime());
        toastTest("スレ終了エラー画面を自動で閉じて検索します");
        MAIN.postDelayed(()->{
            try{
                if(dialog.isShowing()){
                    boolean clicked=clickCancelButton(dialog);
                    if(!clicked||dialog.isShowing()){
                        try{dialog.cancel();}catch(Exception ignored){}
                    }
                    if(dialog.isShowing()){
                        try{dialog.dismiss();}catch(Exception ignored){}
                    }
                }
            }catch(Exception error){android.util.Log.w("Haiagaru","Could not auto-cancel posting-error dialog",error);}
            MAIN.postDelayed(()->{
                finishPostingEditor(dialog);
                MAIN.postDelayed(()->{Object current=response.get();if(current!=null)searchWhenVisible(current,20);},400);
            },250);
        },150);
    }
    /** The background-post fallback dialog is owned by the reader, not the writer Activity. */
    public static void onBackgroundPostingErrorDialogShown(Dialog dialog,Object editorOwner){
        if(dialog==null)return;
        Activity reader=dialogActivity(dialog);
        WeakReference<Object> response=reader==null?PENDING_POSTING_ERRORS.remove(dialog):PENDING_POSTING_ERRORS.remove(reader);
        if(response==null)return;
        Activity editor=Haiagaru.toolbarActivity(editorOwner);
        long now=android.os.SystemClock.elapsedRealtime();
        if(editor!=null)HANDLED_POSTING_ERROR_DIALOGS.put(editor,now);
        if(reader!=null)HANDLED_POSTING_ERROR_DIALOGS.put(reader,now);
        toastTest(reader,"スレ終了エラー画面を自動で閉じて検索します");
        MAIN.postDelayed(()->{
            try{
                if(dialog.isShowing()){
                    boolean clicked=clickCancelButton(dialog);
                    if(!clicked||dialog.isShowing())try{dialog.cancel();}catch(Exception ignored){}
                    if(dialog.isShowing())try{dialog.dismiss();}catch(Exception ignored){}
                }
            }catch(Exception error){android.util.Log.w("Haiagaru","Could not close background posting error dialog",error);}
            MAIN.postDelayed(()->{
                if(editor!=null&&editor!=reader)finishPostingEditorActivity(editor);
                MAIN.postDelayed(()->{Object current=response.get();if(current!=null)searchWhenVisible(current,20);},400);
            },250);
        },150);
    }
    private static boolean clickCancelButton(Dialog dialog){
        try{
            java.lang.reflect.Method getButton=dialog.getClass().getMethod("getButton",int.class);
            int[] buttons={android.content.DialogInterface.BUTTON_NEGATIVE,android.content.DialogInterface.BUTTON_NEUTRAL,android.content.DialogInterface.BUTTON_POSITIVE};
            for(int which:buttons){
                Object btnObj=getButton.invoke(dialog,which);
                if(!(btnObj instanceof Button))continue;
                Button btn=(Button)btnObj;
                if(btn.getVisibility()==View.VISIBLE&&btn.isEnabled()&&isCancelAction(btn.getText())){
                    btn.performClick();
                    return true;
                }
            }
            // If there is only a single visible button (e.g., "OK"), click it to close.
            Button singleVisible=null;int visibleCount=0;
            for(int which:buttons){
                Object btnObj=getButton.invoke(dialog,which);
                if(btnObj instanceof Button){
                    Button btn=(Button)btnObj;
                    if(btn.getVisibility()==View.VISIBLE&&btn.isEnabled()){singleVisible=btn;visibleCount++;}
                }
            }
            if(visibleCount==1&&singleVisible!=null){
                singleVisible.performClick();
                return true;
            }
        }catch(Exception ignored){}
        return false;
    }
    private static boolean isCancelAction(CharSequence label){
        if(label==null)return false;
        String text=java.text.Normalizer.normalize(label.toString(),java.text.Normalizer.Form.NFKC)
                .toLowerCase(Locale.ROOT).replaceAll("\\s+","");
        return text.contains("キャンセル")||text.equals("閉じる")||text.equals("戻る")||text.equals("cancel")||text.equals("close");
    }
    private static String postingErrorSignal(String normalizedText){
        if(normalizedText==null)return null;
        String text=normalizedText.toLowerCase(Locale.ROOT);
        if(isDatDropMessage(text))return AUTO_STOPPER_SIGNAL_KEY;
        if(containsStopperMarker(text))return AUTO_STOPPER_SIGNAL_KEY;
        if(text.contains("最大レス数")||text.contains("最大レス")||text.contains("これ以上書き込め")
                ||text.contains("上限に達")||text.contains("1000を超えて") )return AUTO_LIMIT_SIGNAL_KEY;
        // Edge/したらば can report a terminal post rejection without a 5ch stopper message.
        if(text.contains("書き込めません")||text.contains("書き込みできません"))return AUTO_STOPPER_SIGNAL_KEY;
        return null;
    }
    private static boolean containsStopperMarker(String normalizedText){
        return normalizedText!=null&&(normalizedText.contains("スレッドストッパー")
                ||normalizedText.contains("スレスト")||normalizedText.contains("ストッパー")
                ||isShitarabaStopperMessage(normalizedText));
    }
    private static boolean isShitarabaStopperMessage(String normalizedText){
        return normalizedText!=null&&Pattern.compile("投稿数\\d+:スレッドストップ(?:です)?").matcher(normalizedText).find();
    }
    private static boolean isDatDropMessage(String normalizedText){
        if(normalizedText==null)return false;
        String text=normalizedText.toLowerCase(Locale.ROOT);
        return text.contains("datに書けませんでした")||(text.contains("レスしようとしたら")&&text.contains("dat落ち"))
                ||text.contains("該当するスレッドがありません");
    }
    private static void markDatDropped(Object fragment){
        if(fragment==null)return;
        try{
            RelatedThreadRules.Source source=RelatedThreadRules.source(responseUrl(fragment));
            if(source!=null)DAT_DROPPED_THREADS.add(source.board+"/"+source.id);
        }catch(Exception ignored){}
    }
    private static CharSequence removeInquiryCopyScript(CharSequence message){
        String text=message.toString();
        int function=text.indexOf("function copyingID(");
        if(function<0)return message;
        int error=text.indexOf("ERROR:",function);
        if(error<0)return message;
        int start=text.lastIndexOf("ERROR!!",function);
        if(start<0||function-start>24)start=function;
        android.text.SpannableStringBuilder cleaned=new android.text.SpannableStringBuilder(message);
        cleaned.delete(start,error);
        return cleaned;
    }
    private static Object responseForPostingError(CharSequence message){
        return responseForPostingError(null,message);
    }
    private static Object responseForPostingError(Object owner,CharSequence message){
        Activity activity=dialogActivity(owner);
        Object bound=activity==null?null:responseForTarget(POSTING_TARGETS.get(activity));
        if(bound!=null)return bound;
        Object visible=visibleResponse();if(visible!=null)return visible;
        if(message==null)return null;
        String text=java.text.Normalizer.normalize(message.toString(),java.text.Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        synchronized(RESPONSE_FRAGMENTS){
            for(int i=RESPONSE_FRAGMENTS.size()-1;i>=0;i--){
                Object fragment=RESPONSE_FRAGMENTS.get(i).get();if(fragment==null){RESPONSE_FRAGMENTS.remove(i);continue;}
                try{
                    RelatedThreadRules.Source source=RelatedThreadRules.source(responseUrl(fragment));
                    if(source!=null&&text.contains("/"+source.board.toLowerCase(Locale.ROOT)+"/"+source.id))return fragment;
                }catch(Exception ignored){}
            }
        }
        return null;
    }
    private static Activity dialogActivity(Object dialog){
        if(dialog==null)return null;
        if(dialog instanceof Activity)return (Activity)dialog;
        try{
            Object context=dialog.getClass().getMethod("getContext").invoke(dialog);
            while(context instanceof android.content.ContextWrapper){
                if(context instanceof Activity)return (Activity)context;
                context=((android.content.ContextWrapper)context).getBaseContext();
            }
            if(context instanceof Activity)return (Activity)context;
        }catch(Exception error){android.util.Log.w("Haiagaru","Posting dialog context unavailable",error);}
        return null;
    }
    private static void closePostingEditor(Object dialog){
        Activity activity=dialogActivity(dialog);
        if(activity==null||activity.isFinishing()||activity.isDestroyed())return;
        try{activity.onBackPressed();}catch(Exception error){android.util.Log.w("Haiagaru","Could not close posting editor after end error",error);}
    }
    private static void finishPostingEditor(Object dialog){
        finishPostingEditorActivity(dialogActivity(dialog));
    }
    private static void finishPostingEditorActivity(Activity activity){
        if(activity==null||activity.isFinishing()||activity.isDestroyed())return;
        if(!activity.getClass().getName().contains("ResEdit"))return;
        try{activity.finish();}catch(Exception error){android.util.Log.w("Haiagaru","Could not finish posting editor after end error",error);}
    }
    private static void searchWhenVisible(Object fragment,int retries){
        if(fragment==null)return;
        try{
            if((Boolean)fragment.getClass().getMethod("isResumed").invoke(fragment)
                    &&(Boolean)fragment.getClass().getMethod("isVisible").invoke(fragment)){
                View root=(View)fragment.getClass().getMethod("getView").invoke(fragment);
                if(root!=null&&root.isShown()){searchFromFragment(fragment,true);return;}
            }
        }catch(Exception ignored){}
        if(retries>0)MAIN.postDelayed(()->searchWhenVisible(fragment,retries-1),250);
    }
    /** Called from the native response-fragment command when the user requests refresh. */
    public static void onThreadRefresh(Object fragment,int action){
        if(action!=5&&action!=2131296861&&action!=2131362342&&action!=0x7f090244)return;
        // Overflow monitoring is one-shot per loaded list; arm it again for each explicit refresh.
        trackResponseFragment(fragment);
        markOverflowEligible(fragment);
        searchFromFragment(fragment,true);
    }
    private static void markOverflowEligible(Object fragment){
        try{
            View root=(View)fragment.getClass().getMethod("getView").invoke(fragment);
            View list=root==null?null:FilterPosition.findListForBinding(root);
            if(list==null)return;
            Object adapter=call(list,"getAdapter",new Class<?>[0]);if(adapter==null)return;
            boolean legacy=list instanceof android.widget.ListView;
            int count=((Number)call(adapter,legacy?"getCount":"getItemCount",new Class<?>[0])).intValue();
            java.lang.reflect.Method item=legacy?adapter.getClass().getMethod("getItem",int.class):findResponseItem(adapter);
            item.setAccessible(true);
            RelatedThreadRules.Source source=RelatedThreadRules.source(responseUrl(fragment));
            for(int i=count-1;i>=Math.max(0,count-16);i--){
                Object response=responseModel(item.invoke(adapter,i));if(response==null)continue;
                Object id=ResponseArchiveEntry.field(response,"j");
                Object number=responseNumber(response);
                if(isThreadLimitReached(source,id,number)){
                    boolean ready=recordEndSignal(fragment,AUTO_LIMIT_SIGNAL_KEY);
                    Activity activity=Haiagaru.toolbarActivity(fragment);
                    toastTest(activity,source!=null&&source.shitaraba?"したらば上限を検知":"1000レス到達を検知"
                            +(ready?"・次スレ検索対象に登録":"・検索停止: "+endSignalBlockReason(activity,fragment,AUTO_LIMIT_SIGNAL_KEY,source)));
                    return;
                }
            }
        }catch(Exception error){android.util.Log.w("Haiagaru","226 refresh overflow check unavailable",error);}
    }
    private static void searchFromFragment(Object fragment,boolean fromRefresh){
        if(fragment==null)return;
        Activity activity=Haiagaru.toolbarActivity(fragment);
        if(activity==null||activity.isFinishing()||activity.isDestroyed())return;
        try{
            if(!activity.getSharedPreferences(PREFS,0).getBoolean(AUTO_ENABLED_KEY,false)
                    ||!(Boolean)fragment.getClass().getMethod("isResumed").invoke(fragment)
                    ||!(Boolean)fragment.getClass().getMethod("isVisible").invoke(fragment))return;
            View root=(View)fragment.getClass().getMethod("getView").invoke(fragment);
            if(root==null||!root.isShown())return;
            String url=responseUrl(fragment);
            RelatedThreadRules.Source source=RelatedThreadRules.source(url);
            if(source==null){android.util.Log.w("Haiagaru","Next-thread search skipped: response URL unavailable");return;}
            if(isDatDroppedThread(fragment,source.board+"/"+source.id)
                    &&!activity.getSharedPreferences(PREFS,0).getBoolean(AUTO_SEARCH_DAT_THREADS_KEY,true))return;
            String title=responseTitle(fragment);
            if(title.trim().isEmpty())
                android.util.Log.i("Haiagaru","Response title unavailable in fragment; resolving it from subject.txt");
            String key=source.board+"/"+source.id;
            if(!fromRefresh){
                eligible.add(key);
                return;
            }
            if(!eligible.contains(key))return;
            boolean repeat=activity.getSharedPreferences(PREFS,0).getBoolean(REPEAT_KEY,false);
            synchronized(handled){
                if(handled.contains(key)&&!repeat)return;
                if(handled.size()>=128)handled.clear();
                handled.add(key);
            }
            if(repeat){
                long now=android.os.SystemClock.elapsedRealtime();
                synchronized(lastRefreshSearch){Long last=lastRefreshSearch.get(key);if(last!=null&&now-last<2500)return;lastRefreshSearch.put(key,now);}
            }
            synchronized(automaticSearches){if(!automaticSearches.add(key))return;}
            IO.execute(()->{
                try{loadAutomatic(activity,fragment,source,title,key);}
                finally{automaticSearches.remove(key);}
            });
        }catch(Exception error){android.util.Log.w("Haiagaru","DAT-drop next-thread context unavailable",error);}
    }
    private static String responseUrl(Object fragment)throws Exception{
        if(fragment==null)return null;
        Bundle args=(Bundle)fragment.getClass().getMethod("getArguments").invoke(fragment);
        String fromArgs=args==null?null:args.getString("relUrl");
        if(RelatedThreadRules.source(fromArgs)!=null)return fromArgs;
        String method=ArchiveOrigins.nativeUrlMethod();if(method.isEmpty())return null;
        try{
            java.lang.reflect.Field field=fragment.getClass().getField("E");
            String value=nativeUrl(field.get(fragment),method);
            if(value!=null)return value;
        }catch(ReflectiveOperationException ignored){}
        for(Class<?> type=fragment.getClass();type!=null;type=type.getSuperclass()){
            for(java.lang.reflect.Field field:type.getDeclaredFields())try{
                if(java.lang.reflect.Modifier.isStatic(field.getModifiers())||field.getType().isPrimitive())continue;
                field.setAccessible(true);
                String value=nativeUrl(field.get(fragment),method);
                if(value!=null)return value;
            }catch(ReflectiveOperationException|RuntimeException ignored){}
        }
        return null;
    }
    private static String nativeUrl(Object model,String method){
        if(model==null)return null;
        try{
            java.lang.reflect.Method getter=model.getClass().getMethod(method);
            Object value=getter.invoke(model);
            return value instanceof String&&RelatedThreadRules.source((String)value)!=null?(String)value:null;
        }catch(ReflectiveOperationException|RuntimeException ignored){return null;}
    }
    private static String responseTitle(Object fragment)throws Exception{
        String nativeTitle=DisplayNames.nativeThreadTitle(fragment);
        if(nativeTitle!=null&&!nativeTitle.trim().isEmpty())return nativeTitle;
        for(Class<?> type=fragment.getClass();type!=null;type=type.getSuperclass())try{
            java.lang.reflect.Field field=type.getDeclaredField("aa");field.setAccessible(true);
            Object value=field.get(fragment);
            if(value instanceof CharSequence&&!value.toString().trim().isEmpty())return value.toString();
        }catch(ReflectiveOperationException ignored){}
        Bundle args=(Bundle)fragment.getClass().getMethod("getArguments").invoke(fragment);
        if(args!=null)for(String key:new String[]{Intent.EXTRA_SUBJECT,"subject","title","threadTitle"}){
            String value=args.getString(key);
            if(value!=null&&!value.trim().isEmpty())return value;
        }
        String subjectMethod=PatrolErrorDetails.subjectMethod();
        if(subjectMethod!=null&&!subjectMethod.isEmpty())for(Class<?> type=fragment.getClass();type!=null;type=type.getSuperclass())
            for(java.lang.reflect.Field field:type.getDeclaredFields())try{
                if(java.lang.reflect.Modifier.isStatic(field.getModifiers()))continue;
                field.setAccessible(true);Object model=field.get(fragment);
                if(model==null||!model.getClass().getName().equals("jp.syoboi.a2chMate.client.BBSUrlInfo"))continue;
                java.lang.reflect.Method getter=model.getClass().getDeclaredMethod(subjectMethod);getter.setAccessible(true);
                Object value=getter.invoke(model);
                if(value instanceof CharSequence&&!value.toString().trim().isEmpty())return value.toString();
            }catch(ReflectiveOperationException|RuntimeException ignored){}
        return "";
    }

    private static String subjectTitle(String subject,long threadId){
        if(subject==null||threadId<=0)return "";
        Pattern row=Pattern.compile("^("+Pattern.quote(Long.toString(threadId))+")(?:\\.dat<>|\\.cgi,)(.*?)(?: \\(\\d{1,7}\\))?$");
        for(String line:subject.split("\\r?\\n")){
            Matcher match=row.matcher(line);
            if(!match.matches())continue;
            String title=Html.fromHtml(match.group(2),Html.FROM_HTML_MODE_LEGACY).toString().trim();
            if(!title.isEmpty())return title;
        }
        return "";
    }

    // 自動検索
    private static void loadAutomatic(Activity activity,Object fragment,RelatedThreadRules.Source source,String title,String key){
        WeakReference<Object> owner=new WeakReference<>(fragment);
        try{
            if(!automaticAllowed(activity,fragment,source,key)){handled.remove(key);return;}
            String subject=fetch(source);
            String searchTitle=title;
            if(searchTitle==null||searchTitle.trim().isEmpty())searchTitle=subjectTitle(subject,source.id);
            if(searchTitle==null||searchTitle.trim().isEmpty())
                throw new IOException("Current thread title missing from subject.txt");
            final String resolvedTitle=searchTitle;
            android.util.Log.i("Haiagaru","Next-thread candidate search started with resolved title");
            List<RelatedThreadRules.Row> rows=RelatedThreadRules.automaticCandidates(subject,resolvedTitle,source.id);
            android.util.Log.i("Haiagaru","Next-thread candidate count="+rows.size());
            if(rows.isEmpty()){
                activity.runOnUiThread(()->{
                    Object current=owner.get();
                    if(current==null||activity.isFinishing()||activity.isDestroyed()
                            ||Haiagaru.toolbarActivity(current)!=activity){handled.remove(key);return;}
                    try{
                        if(!(Boolean)current.getClass().getMethod("isResumed").invoke(current)
                                ||!(Boolean)current.getClass().getMethod("isVisible").invoke(current)){
                            handled.remove(key);return;
                        }
                        RelatedThreadRules.Source currentSource=RelatedThreadRules.source(responseUrl(current));
                        if(!automaticAllowed(activity,current,currentSource,key)){handled.remove(key);return;}
                        if(startNativeNextThreadSearch(activity,current,resolvedTitle)){
                            Toast.makeText(activity,"次スレ候補は0件でした。ChMate標準の次スレ検索を開始しました",Toast.LENGTH_LONG).show();
                            return;
                        }
                    }catch(Exception error){android.util.Log.w("Haiagaru","Native next-thread fallback failed",error);}
                    handled.remove(key);
                    Toast.makeText(activity,"次スレ候補は0件でした。ChMate標準の次スレ検索を開始できませんでした",Toast.LENGTH_LONG).show();
                });
                return;
            }
            activity.runOnUiThread(()->{
                Object current=owner.get();
                if(current==null||activity.isFinishing()||activity.isDestroyed()
                        ||Haiagaru.toolbarActivity(current)!=activity){handled.remove(key);return;}
                try{
                    if(!(Boolean)current.getClass().getMethod("isResumed").invoke(current)
                            ||!(Boolean)current.getClass().getMethod("isVisible").invoke(current)){handled.remove(key);return;}
                    RelatedThreadRules.Source currentSource=RelatedThreadRules.source(responseUrl(current));
                    if(currentSource==null||source.id!=currentSource.id||!source.board.equals(currentSource.board)){handled.remove(key);return;}
                    if(!automaticAllowed(activity,current,currentSource,key)){handled.remove(key);return;}
                }catch(Exception ignored){handled.remove(key);return;}
                showAutomaticDialog(activity,current,source,resolvedTitle,rows);
            });
        }catch(Exception error){
            android.util.Log.w("Haiagaru","DAT-drop next-thread search failed; trying native search",error);
            activity.runOnUiThread(()->{
                Object current=owner.get();
                if(current!=null&&!activity.isFinishing()&&!activity.isDestroyed()
                        &&Haiagaru.toolbarActivity(current)==activity){
                    try{
                        if((Boolean)current.getClass().getMethod("isResumed").invoke(current)
                                &&(Boolean)current.getClass().getMethod("isVisible").invoke(current)
                                &&automaticAllowed(activity,current,RelatedThreadRules.source(responseUrl(current)),key)
                                &&startNativeNextThreadSearch(activity,current,title))return;
                    }catch(Exception nativeError){android.util.Log.w("Haiagaru","Native next-thread fallback after fetch failure failed",nativeError);}
                }
                handled.remove(key);
                if(!activity.isFinishing()&&!activity.isDestroyed())
                    Toast.makeText(activity,"次スレ候補を取得できず、標準検索も開始できませんでした",Toast.LENGTH_LONG).show();
            });
        }
    }
    /** Reuse ChMate's own next-thread search entry point when Haiagaru has no candidates. */
    private static boolean startNativeNextThreadSearch(Activity activity,Object fragment,String title)throws Exception{
        ClassLoader loader=fragment.getClass().getClassLoader();
        Class<?> fragmentType=loader.loadClass("androidx.fragment.app.Fragment");
        if(!fragmentType.isInstance(fragment))return false;
        String url=responseUrl(fragment);if(url==null||url.isEmpty())return false;
        Bundle args=new Bundle();
        args.putString(Intent.EXTRA_SUBJECT,title);
        args.putInt("actMode",1);
        args.putString("relUrl",url);
        args.putBoolean(EXTRA_NATIVE_FALLBACK,true);
        try{
            Class<?> legacySearch=loader.loadClass("o.r8lambdaGCnF6WpW_bFarRe7yCX2B6KzQ");
            java.lang.reflect.Constructor<?> constructor=legacySearch.getDeclaredConstructor();
            constructor.setAccessible(true);
            Object searchFragment=constructor.newInstance();
            legacySearch.getMethod("setArguments",Bundle.class).invoke(searchFragment,args);
            int containerId=((Number)fragmentType.getMethod("getId").invoke(fragment)).intValue();
            if(containerId==0)return false;
            Object manager=fragmentType.getMethod("getParentFragmentManager").invoke(fragment);
            Object transaction=manager.getClass().getMethod("beginTransaction").invoke(manager);
            transaction.getClass().getMethod("replace",int.class,fragmentType).invoke(transaction,containerId,searchFragment);
            transaction.getClass().getMethod("addToBackStack",String.class).invoke(transaction,new Object[]{null});
            transaction.getClass().getMethod("commit").invoke(transaction);
            android.util.Log.i("Haiagaru","Started native ChMate 191 next-thread search fragment");
            return true;
        }catch(ClassNotFoundException missingLegacySearch){
            // Newer ChMate versions use their native navigation helper below.
        }
        Class<?> modeType=loader.loadClass("o.getAdChoicesView");
        java.lang.reflect.Field modeField=modeType.getDeclaredField("d");modeField.setAccessible(true);
        Object mode=modeField.get(null);if(mode==null)return false;
        java.lang.reflect.Field valueField=modeType.getDeclaredField("value");valueField.setAccessible(true);
        int modeValue=((Number)valueField.get(mode)).intValue();
        args.putInt("actMode",modeValue);
        Class<?> entry=loader.loadClass("jp.syoboi.a2chMate.RoidonApp$RemoteActionCompatParcelizer");
        java.lang.reflect.Method search=entry.getDeclaredMethod("e",Activity.class,fragmentType,int.class,String.class,Bundle.class);
        search.setAccessible(true);search.invoke(null,activity,fragment,0,url,args);return true;
    }
    private static void showAutomaticDialog(Activity activity,Object fragment,RelatedThreadRules.Source source,String title,List<RelatedThreadRules.Row> rows){
        String threadKey=source.board+"/"+source.id;
        if(!automaticDialogs.add(threadKey))return;
        boolean autoMove=activity.getSharedPreferences(PREFS,0).getBoolean(AUTO_MOVE_KEY,true);
        String[] labels=new String[rows.size()];
        for(int i=0;i<labels.length;i++){
            RelatedThreadRules.Row row=rows.get(i);
            labels[i]=(i+1)+". "+Html.fromHtml(row.title).toString()+"  (一致度 "+row.score+")";
        }
        final boolean[] opening={false};
        HaiagaruDialog dialog=new HaiagaruDialog.Builder(activity).setTitle(autoMove?"次スレ候補 (10秒後に移動)":"次スレ候補")
                .setMessage(autoMove?"候補を選ぶと、そのスレをすぐ開きます。選ばない場合は10秒後に最有力候補を開きます。":"候補を選ぶと、そのスレを開きます。自動移動はオフです。")
                .setItems(labels,(d,index)->{opening[0]=true;openCandidate(activity,source,rows.get(index),true);})
                .setNeutralButton("標準の検索結果",(d,w)->{
                    try{
                        if(!startNativeNextThreadSearch(activity,fragment,title))
                            Toast.makeText(activity,"ChMate標準の次スレ検索を開始できませんでした",Toast.LENGTH_LONG).show();
                    }catch(Exception error){
                        android.util.Log.w("Haiagaru","Native next-thread search button failed",error);
                        Toast.makeText(activity,"ChMate標準の次スレ検索を開始できませんでした",Toast.LENGTH_LONG).show();
                    }
                })
                .setPositiveButton("はい",(d,w)->{opening[0]=true;openCandidate(activity,source,rows.get(0),true);})
                .setNegativeButton("いいえ",(d,w)->{}).create();
        dialog.setOnDismissListener(d->{MAIN.removeCallbacksAndMessages(dialog);automaticDialogs.remove(threadKey);});
        try{dialog.show();}catch(RuntimeException error){automaticDialogs.remove(threadKey);throw error;}
        if(autoMove){
            final int[] remaining={10};Runnable[] tick=new Runnable[1];tick[0]=()->{
                if(!dialog.isShowing()||opening[0])return;
                remaining[0]--;
                if(remaining[0]<=0){opening[0]=true;dialog.dismiss();openCandidate(activity,source,rows.get(0),true);return;}
                dialog.setTitle("次スレ候補 ("+remaining[0]+"秒後に自動移動)");
                MAIN.postAtTime(tick[0],dialog,android.os.SystemClock.uptimeMillis()+1000);
            };
            MAIN.postAtTime(tick[0],dialog,android.os.SystemClock.uptimeMillis()+1000);
        }
    }
    private static String candidateUrl(RelatedThreadRules.Source source,RelatedThreadRules.Row row){
        return source.origin+(source.shitaraba?"/bbs/read.cgi/":"/test/read.cgi/")+source.board+"/"+row.id+"/";
    }
    private static void openCandidate(Activity activity,RelatedThreadRules.Source source,RelatedThreadRules.Row row){
        openCandidate(activity,source,row,false);
    }
    private static void openCandidate(Activity activity,RelatedThreadRules.Source source,RelatedThreadRules.Row row,boolean carryStoppedBody){
        String url=candidateUrl(source,row);
        Intent intent=new Intent(Intent.ACTION_VIEW,android.net.Uri.parse(url));
        intent.setClassName(activity,"jp.syoboi.a2chMate.activity.ResListActivity");
        try{
            activity.startActivity(intent);
            if(carryStoppedBody)stageStoppedPostBody(activity,source,row);
        }catch(Exception error){Toast.makeText(activity,"次スレを開けませんでした",Toast.LENGTH_LONG).show();}
    }
    private static boolean automaticAllowed(Activity activity,Object fragment,RelatedThreadRules.Source source,String key){
        if(activity==null||source==null||!activity.getSharedPreferences(PREFS,0).getBoolean(AUTO_ENABLED_KEY,false))return false;
        return !isDatDroppedThread(fragment,key)||activity.getSharedPreferences(PREFS,0).getBoolean(AUTO_SEARCH_DAT_THREADS_KEY,true);
    }
    private static String fetch(RelatedThreadRules.Source source)throws Exception {
        HttpURLConnection c=(HttpURLConnection)new URL(source.origin+"/"+source.board+"/subject.txt").openConnection();
        c.setConnectTimeout(10000);c.setReadTimeout(15000);c.setInstanceFollowRedirects(false);
        try {
            if(c.getResponseCode()!=200)throw new IOException("HTTP "+c.getResponseCode());
            try(InputStream in=c.getInputStream();ByteArrayOutputStream out=new ByteArrayOutputStream()){
                byte[] buffer=new byte[8192];int n;
                while((n=in.read(buffer))!=-1){if(out.size()+n>4*1024*1024)throw new IOException("Subject too large");out.write(buffer,0,n);}
                String type=c.getContentType();
                java.util.regex.Matcher charset=java.util.regex.Pattern.compile("charset\\s*=\\s*[\"']?([^;\\s\"']+)",java.util.regex.Pattern.CASE_INSENSITIVE).matcher(type==null?"":type);
                Charset encoding=Charset.forName(charset.find()?charset.group(1):source.shitaraba?"EUC-JP":source.origin.contains("eddibb.cc")?"UTF-8":"MS932");
                String text=new String(out.toByteArray(),encoding);
                if(!text.matches("(?s).*\\d{9,11}(?:\\.dat<>|\\.cgi,).*"))throw new IOException("Invalid subject response");
                return text;
            }
        }finally{c.disconnect();}
    }
    private static boolean attached(Object f,Activity a){
        try{return !a.isFinishing()&&!a.isDestroyed()&&(Boolean)f.getClass().getMethod("isAdded").invoke(f)
                &&(Boolean)f.getClass().getMethod("isResumed").invoke(f)
                &&a==f.getClass().getMethod("getActivity").invoke(f);}
        catch(Exception e){return false;}
    }
    private static void load(Activity a,Object fragment,RelatedThreadRules.Source source,String title){
        try {
            String subject=fetch(source);List<RelatedThreadRules.Row> rows=RelatedThreadRules.candidates(subject,title,source.id);
            boolean missing=!RelatedThreadRules.listed(subject,source.id);
            a.runOnUiThread(()->{
                if(!attached(fragment,a)||!a.getSharedPreferences(PREFS,0).getBoolean(KEY,false)){OPEN.remove(fragment);return;}
                String[] labels=new String[rows.size()];for(int i=0;i<labels.length;i++)labels[i]=Html.fromHtml(rows.get(i).title).toString();
                HaiagaruDialog.Builder dialog=new HaiagaruDialog.Builder(a).setTitle(missing?"関連・次スレ候補":"次スレ検索・関連候補")
                        .setNegativeButton("標準の検索結果に戻る",(d,w)->{});
                if(rows.isEmpty())dialog.setMessage("関連候補は見つかりませんでした。標準の検索結果も確認できます。");
                else dialog.setItems(labels,(d,index)->{
                    openCandidate(a,source,rows.get(index));
                });
                dialog.setOnDismissListener(d->OPEN.remove(fragment)).show();
            });
        }catch(Exception error){a.runOnUiThread(()->{OPEN.remove(fragment);if(attached(fragment,a))Toast.makeText(a,"関連候補を取得できませんでした。標準の検索結果を確認してください",Toast.LENGTH_LONG).show();});}
    }
}
