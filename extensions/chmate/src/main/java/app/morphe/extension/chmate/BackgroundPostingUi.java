package app.morphe.extension.chmate;

import android.app.Activity;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.widget.EditText;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

/** Returns to the calling screen while the native ChMate posting task remains alive. */
public final class BackgroundPostingUi {
    static final String ENABLED = "backgroundPostingUi";
    static final String ENABLED_V2 = "backgroundPostingUiV3";
    static final String ENABLED_V3 = "backgroundPostingUiV2";
    static final String V2_RELOAD_DELAY_MS = "backgroundPostingV2ReloadDelayMs";
    static final int DEFAULT_V2_RELOAD_DELAY_MS = 1000;
    static final String V2_RELOAD_DELAY_SECONDS = "backgroundPostingV2ReloadDelaySeconds";
    static final int DEFAULT_V2_RELOAD_DELAY_SECONDS = 1;
    private static final String TAG = "Haiagaru.Posting";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Map<Object, Binding> BINDINGS = Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<Activity, WeakReference<Object>> READERS = new WeakHashMap<>();
    private static final Map<Object, Binding> POST_REFRESH = new WeakHashMap<>();
    private static final Map<Object, Boolean> POST_TASKS_WATCHED = Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<Object, Long> POST_CANCEL_NOTICE = new WeakHashMap<>();
    private static final Map<Object, Binding> POST_RELOAD = new WeakHashMap<>();
    private static volatile WeakReference<Activity> lastPaused = new WeakReference<>(null);
    private static WeakReference<Activity> statusToastOwner = new WeakReference<>(null);
    private static android.widget.Toast statusToast;

    private static final class Binding {
        final WeakReference<Object> fragment;
        final WeakReference<Activity> editor;
        final WeakReference<Activity> parent;
        final WeakReference<EditText> body;
        final String version;
        final WeakReference<Object> reader;
        final String thread;
        final String postTarget;
        final boolean keepEditorUntilSuccess;
        int mode;
        Object[] previousTasks;
        Object candidateTask;
        int candidateTaskSlot = -1;
        int candidateTaskStablePolls;
        int attempt;
        boolean waiting;
        boolean refreshOnSuccess;
        boolean refreshScheduled;
        boolean refreshDispatched;
        long refreshDueAtMs;
        int reloadDelayMs;
        boolean hidden;
        boolean failed;
        boolean succeeded;
        WeakReference<Object> nextReader;
        String submittedBody;

        Binding(Object fragment, Activity editor, Activity parent, String version, String thread,
                String postTarget, EditText body) {
            this.fragment = new WeakReference<>(fragment);
            this.editor = new WeakReference<>(editor);
            this.parent = new WeakReference<>(parent);
            this.body = new WeakReference<>(body);
            this.version = version;
            WeakReference<Object> activeReader = READERS.get(parent);
            this.reader = activeReader == null ? new WeakReference<>(null) : activeReader;
            this.thread = thread;
            this.postTarget = postTarget;
            this.keepEditorUntilSuccess = keepEditorUntilSuccess(postTarget);
        }
    }

    static void activityPaused(Activity activity) {
        if (activity == null || isEditor(activity)) return;
        lastPaused = new WeakReference<>(activity);
    }

    static void bind(Object fragment, Object model) { bind(fragment, model, null, null, null); }

    static void bind(Object fragment, Object model, String thread, EditText body, String postTarget) {
        try {
            Activity editor = (Activity) fragment.getClass().getMethod("getActivity").invoke(fragment);
            if (editor == null || !isEditor(editor)) return;
            String version = editor.getPackageManager().getPackageInfo(editor.getPackageName(), 0).versionName;
            if (!supported(version)) return;
            Activity parent = lastPaused.get();
            if (!validParent(editor, parent)) parent = null;
            Binding existing = BINDINGS.get(fragment);
            if (existing != null && existing.editor.get() == editor && existing.body.get() == body
                    && java.util.Objects.equals(existing.postTarget, postTarget)) return;
            Binding binding = new Binding(fragment, editor, parent, version, thread, postTarget, body);
            binding.previousTasks = taskObjects(fragment, version);
            BINDINGS.put(fragment, binding);
            if (model != fragment) BINDINGS.put(model, binding);
        } catch (Throwable error) {
            android.util.Log.w(TAG, "Background posting binding unavailable", error);
        }
    }

    public static void readerResumed(Object reader) {
        Activity activity = ExternalBoardAuth.activity(reader);
        if (activity != null) READERS.put(activity, new WeakReference<>(reader));
    }

    /** The reader's original post-result path is already issuing its update. */
    public static void nativeReload(Object reader) {
        Binding successful = POST_RELOAD.remove(reader);
        if (successful != null && successful.succeeded) try {
            String opened = NativeThreadContext.url(NativeThreadContext.board(reader, successful.version), successful.version, 1);
            if (sameThread(successful.thread, opened) && readerDownloading(reader, successful.version))
                POST_CANCEL_NOTICE.put(reader, android.os.SystemClock.uptimeMillis() + 5000);
        } catch (Exception ignored) { }
        Binding pending = POST_REFRESH.get(reader);
        if (pending == null) return;
        // Mode 2 schedules its own post-submit refresh; an ordinary Activity
        // resume check must not consume that fallback before it is dispatched.
        if (pending.mode == 2) return;
        // The same native result path can run after a backgrounded editor finishes.
        // Keep our fallback only if ChMate would cancel a refresh already in progress.
        try {
            if (!readerDownloading(reader, pending.version)) POST_REFRESH.remove(reader);
        } catch (ReflectiveOperationException ignored) { }
    }

    /** Diagnostic entry point for the native editor result callback. */
    public static void nativePostCallbackEntered(Object callback) {
        android.util.Log.i(TAG, "Native post result callback entered: "
                + (callback == null ? "null" : callback.getClass().getName()));
    }

    /** Observe 242's response before the native callback's lifecycle guard. */
    public static void nativePostResponse(Object callback, Object result) {
        Object fragment = findFragment(callback, 0);
        Binding binding = BINDINGS.get(fragment);
        if (binding == null || binding.mode != 2 || !isSuccessfulPostResult(result, binding.version)) return;
        android.util.Log.i(TAG, "Native post response succeeded; detached success path will keep ChMate bookkeeping active");
    }

    /**
     * Resolve the Activity for native post-result code without bringing the editor
     * forward. When its Fragment is detached, setting 2 may still finish the native
     * success bookkeeping against the retained editor Activity in the back stack.
     */
    public static Activity nativePostActivity(Object callback, Object result) {
        Object fragment = findFragment(callback, 0);
        Activity attached = attachedActivity(fragment);
        if (attached != null) return attached;
        Binding binding = BINDINGS.get(fragment);
        if (binding == null || binding.mode != 2) return null;
        boolean success = isSuccessfulPostResult(result, binding.version);
        boolean nativeError = isError(result, binding.version);
        boolean cookieConfirmation = binding.failed && isSuccessfulPostResult(result, binding.version)
                && isCookieConfirmationResult(result, binding.version);
        if (!(binding.hidden && success) && !(binding.failed && nativeError) && !cookieConfirmation) return null;
        Activity editor = binding.editor.get();
        if (editor == null || editor.isDestroyed()) return null;
        android.util.Log.i(TAG, "Using retained background editor Activity for native post-success bookkeeping");
        return editor;
    }

    private static Activity attachedActivity(Object fragment) {
        if (fragment == null) return null;
        try {
            Object activity = fragment.getClass().getMethod("getActivity").invoke(fragment);
            return activity instanceof Activity ? (Activity) activity : null;
        } catch (Throwable ignored) { return null; }
    }

    public static void nativeSetActivityResult(Activity activity, int result) {
        if (activity != null && !activity.isDestroyed()) activity.setResult(result);
    }

    public static void nativeFinishActivity(Activity activity) {
        if (activity != null && !activity.isDestroyed() && !activity.isFinishing()) activity.finish();
    }

    public static boolean consumePostReloadCancellation(Object reader) {
        Long deadline = POST_CANCEL_NOTICE.remove(reader);
        return deadline != null && android.os.SystemClock.uptimeMillis() <= deadline;
    }

    private static void rememberPostReload(Binding binding) {
        if (!"0.8.10.242 dev".equals(binding.version) || binding.thread == null) return;
        WeakReference<Object> current = READERS.get(binding.parent.get());
        Object reader = current == null ? binding.reader.get() : current.get();
        if (reader == null) return;
        POST_RELOAD.put(reader, binding);
        MAIN.postDelayed(() -> { if (POST_RELOAD.get(reader) == binding) POST_RELOAD.remove(reader); }, 10000);
    }

    static boolean keepEditorUntilSuccess(String url) {
        return HiddenIdRules.fiveCh(url) || GlobalTitleSearchRules.pink(url);
    }

    private static boolean supportsNewPostingModes(String address) {
        try {
            String host = android.net.Uri.parse(address).getHost();
            return HiddenIdRules.fiveCh(address) || GlobalTitleSearchRules.pink(address)
                    || ("bbs.eddibb.cc".equalsIgnoreCase(host)
                    || "bbs.eddibb.net".equalsIgnoreCase(host)
                    || "bbs.eddibb.org".equalsIgnoreCase(host))
                    || "jbbs.shitaraba.net".equalsIgnoreCase(host)
                    || "jbbs.livedoor.jp".equalsIgnoreCase(host);
        } catch (RuntimeException invalid) { return false; }
    }

    /** Hide only the rendered progress dialog; keep the native send state and callbacks. */
    public static String visibleProgress(Object owner, String message) {
        if (message == null) return null;
        Binding binding = BINDINGS.get(owner);
        if (binding == null || !(binding.mode == 3 || (binding.mode == 1 && binding.keepEditorUntilSuccess))
                || !binding.refreshOnSuccess) return message;
        Activity editor = binding.editor.get();
        if (editor == null || !modeEnabled(editor, binding.mode)) return message;
        int resource = binding.version.contains("191") ? 0x7f1202ca
                : binding.version.contains("226") ? 0x7f1002c0 : 0x7f1002bf;
        return message.equals(editor.getString(resource)) ? null : message;
    }

    public static void nativePosted(Object callback, Object result) {
        Object fragment = findFragment(callback, 0);
        Binding binding = BINDINGS.get(fragment);
        if (binding == null) {
            android.util.Log.w(TAG, "Post success callback had no editor binding: "
                    + (callback == null ? "null" : callback.getClass().getName()));
            return;
        }
        if (binding.mode == 2 && binding.thread != null && (!isSuccessfulPostResult(result, binding.version)
                || isCookieConfirmationResult(result, binding.version))) {
            android.util.Log.i(TAG, "Setting-2 success tail ignored: no posted response number");
            PendingOwnPostMarks.discard(binding.editor.get(), binding.postTarget, binding.submittedBody);
            return;
        }
        final boolean wasHidden;
        synchronized (binding) {
            if (binding.succeeded) return;
            wasHidden = binding.hidden;
            binding.succeeded = true;
            binding.waiting = false;
            binding.failed = false;
        }
        android.util.Log.i(TAG, "Native post success callback received; background return=" + wasHidden);
        if (Looper.myLooper() == Looper.getMainLooper()) rememberPostReload(binding);
        else MAIN.post(() -> rememberPostReload(binding));
        clearStatusToast(binding.parent.get());
        final long finalRefreshDelayMs = binding.mode == 2 ? binding.reloadDelayMs : 0;
        if (binding.mode == 2 && binding.thread != null) {
            PendingOwnPostMarks.confirm(binding.editor.get(), binding.postTarget, binding.submittedBody);
        }
        // This runs only after ChMate's native success bookkeeping callback.
        clearSubmittedEdgeDraft(binding);
        if (binding.thread == null || !(binding.hidden || binding.refreshOnSuccess)) return;
        if (Looper.myLooper() != Looper.getMainLooper()) {
            MAIN.post(() -> {
                openNextEditor(binding);
                queueReaderRefresh(binding, finalRefreshDelayMs);
            });
        } else {
            openNextEditor(binding);
            queueReaderRefresh(binding, finalRefreshDelayMs);
        }
    }

    /** Compatibility entry point for existing diagnostics and non-setting-2 callers. */
    public static void nativePosted(Object callback) {
        nativePosted(callback, null);
    }

    private static void queueReaderRefresh(Binding binding) {
        queueReaderRefresh(binding, binding.mode == 2 ? binding.reloadDelayMs : 350);
    }

    private static void queueReaderRefresh(Binding binding, long delayMs) {
        synchronized (binding) {
            if (binding.refreshScheduled || binding.refreshDispatched) return;
            binding.refreshScheduled = true;
            long now = android.os.SystemClock.uptimeMillis();
            if (binding.refreshDueAtMs <= now) binding.refreshDueAtMs = now + Math.max(0, delayMs);
            delayMs = Math.max(0, binding.refreshDueAtMs - now);
        }
        WeakReference<Object> active = READERS.get(binding.parent.get());
        Object reader = active == null ? binding.reader.get() : active.get();
        if (reader == null) {
            synchronized (binding) { binding.refreshScheduled = false; }
            android.util.Log.w(TAG, "Post-success reader refresh skipped: reader unavailable");
            openNextEditor(binding);
            return;
        }
        POST_REFRESH.put(reader, binding);
        refreshAfterPost(reader, binding, 0, delayMs);
    }

    /** Clear only the submitted Edge reply after native success; preserve edits made while it sent. */
    private static void clearSubmittedEdgeDraft(Binding binding) {
        if (!isEdgeThread(binding.postTarget)) return;
        EditText body = binding.body.get();
        String submitted = binding.submittedBody;
        if (submitted == null) return;
        Runnable clear = () -> {
            if (body != null && (body.getText().length()==0 || submitted.contentEquals(body.getText()))) {
                body.setText("");
                body.setSelection(0);
                Object fragment = binding.fragment.get();
                if (fragment != null) try {
                    fragment.getClass().getMethod("haiagaruSaveExternalDraft").invoke(fragment);
                } catch (ReflectiveOperationException error) {
                    android.util.Log.w(TAG, "Submitted draft persistence unavailable", error);
                }
            }
        };
        if (Looper.myLooper() == Looper.getMainLooper()) clear.run();
        else MAIN.post(clear);
    }

    private static boolean isEdgeThread(String address) {
        try {
            String host=android.net.Uri.parse(address).getHost();
            return "bbs.eddibb.cc".equalsIgnoreCase(host)||"bbs.eddibb.net".equalsIgnoreCase(host)||"bbs.eddibb.org".equalsIgnoreCase(host);
        } catch (RuntimeException invalid) { return false; }
    }

    private static void refreshAfterPost(Object reader, Binding binding, int attempt, long initialDelayMs) {
        MAIN.postDelayed(() -> {
            if (POST_REFRESH.get(reader) != binding) return;
            Activity parent = binding.parent.get();
            if (parent == null || parent.isFinishing() || parent.isDestroyed()
                    || ExternalBoardAuth.activity(reader) != parent) {
                POST_REFRESH.remove(reader);
                synchronized (binding) { binding.refreshScheduled = false; }
                return;
            }
            try {
                String url = NativeThreadContext.url(NativeThreadContext.board(reader, binding.version), binding.version, 1);
                if (!sameThread(binding.thread, url)) {
                    POST_REFRESH.remove(reader);
                    synchronized (binding) { binding.refreshScheduled = false; }
                    android.util.Log.i(TAG, "Post-success reader refresh skipped: reader is on another thread");
                    return;
                }
                if (!Boolean.TRUE.equals(reader.getClass().getMethod("isResumed").invoke(reader))
                        || readerDownloading(reader, binding.version)) {
                    if (attempt < 120) refreshAfterPost(reader, binding, attempt + 1, initialDelayMs);
                    else {
                        POST_REFRESH.remove(reader);
                        synchronized (binding) { binding.refreshScheduled = false; }
                        android.util.Log.w(TAG, "Post-success reader refresh timed out waiting for reader resume");
                        openNextEditor(binding);
                    }
                    return;
                }
                if (OpenTabsRefresh.refreshWatchedFragment(reader)) {
                    POST_REFRESH.remove(reader);
                    synchronized (binding) {
                        binding.refreshScheduled = false;
                        binding.refreshDispatched = true;
                    }
                    android.util.Log.i(TAG, "Post-success reader refresh dispatched");
                    openNextEditor(binding);
                } else if (attempt < 120) {
                    refreshAfterPost(reader, binding, attempt + 1, initialDelayMs);
                } else {
                    POST_REFRESH.remove(reader);
                    synchronized (binding) { binding.refreshScheduled = false; }
                    android.util.Log.w(TAG, "Post-success reader refresh timed out waiting for reader");
                    openNextEditor(binding);
                }
            } catch (Exception error) {
                POST_REFRESH.remove(reader);
                synchronized (binding) { binding.refreshScheduled = false; }
                android.util.Log.w(TAG, "Post-success reader refresh unavailable", error);
                openNextEditor(binding);
            }
        }, attempt == 0 ? initialDelayMs : 250);
    }

    private static boolean readerDownloading(Object reader, String version) throws ReflectiveOperationException {
        if ("0.8.10.242 dev".equals(version)) {
            Object modelDelegate = NativeFields.find(reader.getClass(), "t").get(reader);
            Method getValue = modelDelegate.getClass().getMethod("getValue");
            getValue.setAccessible(true);
            Object model = getValue.invoke(modelDelegate);
            Object job = NativeFields.find(model.getClass(), "aI").get(model);
            if (job == null) return false;
            Class<?> contract = Class.forName("o.zzcma", false, job.getClass().getClassLoader());
            return Boolean.TRUE.equals(contract.getMethod("O_").invoke(job));
        }

        boolean old = "0.8.10.191 dev".equals(version);
        Object task = NativeFields.find(reader.getClass(), old ? "K" : "B").get(reader);
        if (task == null) return false;
        Field status = NativeFields.find(task.getClass(), old ? "g" : "f");
        Field running = status.getType().getDeclaredField(old ? "d" : "b");
        running.setAccessible(true);
        // Native uses this state to decide whether the refresh button cancels.
        return status.get(task) == running.get(null);
    }

    static boolean sameThread(String posted, String opened) {
        if (posted == null || opened == null) return false;
        ThreadWatchRules.Target first = ThreadWatchRules.target(posted);
        ThreadWatchRules.Target second = ThreadWatchRules.target(opened);
        if (first != null && second != null) return first.url.equals(second.url);
        return GlobalTitleSearchRules.key(posted).equals(GlobalTitleSearchRules.key(opened));
    }

    /** Snapshot before native submit mutates its task fields. */
    public static void beforeNativeSubmit(Object owner) {
        Binding binding = BINDINGS.get(owner);
        if (binding == null) return;
        Activity editor = binding.editor.get();
        EditText body = binding.body.get();
        synchronized (binding) {
            binding.succeeded = false;
            binding.nextReader = null;
            binding.submittedBody = body == null ? null : body.getText().toString();
            binding.attempt++;
            binding.waiting = false;
            binding.refreshOnSuccess = false;
            binding.refreshScheduled = false;
            binding.refreshDispatched = false;
            binding.refreshDueAtMs = 0;
            binding.reloadDelayMs = 0;
            binding.hidden = false;
            binding.failed = false;
            if (editor == null || !validParent(editor, binding.parent.get())) return;
            binding.mode = postingMode(editor, binding.postTarget);
            if (binding.mode == 2) {
                try {
                    int seconds = SettingsProfiles.prefs(editor).getInt(V2_RELOAD_DELAY_SECONDS,
                            DEFAULT_V2_RELOAD_DELAY_SECONDS);
                    binding.reloadDelayMs = seconds * 1000;
                } catch (Throwable ignored) {
                    binding.reloadDelayMs = DEFAULT_V2_RELOAD_DELAY_MS;
                }
            }
            if (binding.mode == 3 || (binding.mode == 1 && binding.keepEditorUntilSuccess)) {
                binding.refreshOnSuccess = true;
                return;
            }
            if (binding.mode == 0) return;
            if (binding.mode == 2) binding.refreshOnSuccess = true;
            binding.waiting = true;
            binding.previousTasks = taskObjects(binding.fragment.get(), binding.version);
            binding.candidateTask = null;
            binding.candidateTaskSlot = -1;
            binding.candidateTaskStablePolls = 0;
        }
        if (binding.mode == 2 && binding.thread != null) {
            int baseline = -1;
            Object reader = binding.reader.get();
            if (reader != null) try { baseline = ExtraQuickFilters.lastResponseNumber(reader); }
            catch (Exception error) { android.util.Log.w(TAG, "Could not snapshot response count for own-post matching", error); }
            if (baseline >= 0) PendingOwnPostMarks.reserve(editor, binding.postTarget, binding.submittedBody, baseline);
            else android.util.Log.w(TAG, "Own-post reservation skipped because the thread response count is unavailable");
        }
    }

    /** Called after the unmodified native submit method returns. */
    public static void afterNativeSubmit(Object owner) {
        Binding binding = BINDINGS.get(owner);
        if (binding == null) return;
        synchronized (binding) {
            if (!binding.waiting) return;
        }
        poll(binding, binding.attempt, 0);
    }

    private static void poll(Binding binding, int attempt, int elapsedMs) {
        MAIN.postDelayed(() -> {
            synchronized (binding) {
                if (attempt != binding.attempt || !binding.waiting || binding.failed) return;
            }
            Activity editor = binding.editor.get();
            Object fragment = binding.fragment.get();
            Activity parent = binding.parent.get();
            if (editor == null || fragment == null || editor.isFinishing() || editor.isDestroyed()) {
                cancelPendingAttempt(binding);
                return;
            }
            if (!modeEnabled(editor, binding.mode) || !validParent(editor, parent)) {
                synchronized (binding) { binding.waiting = false; }
                cancelPendingAttempt(binding);
                return;
            }
            int taskSlot = observeNewTask(fragment, binding);
            if (taskSlot >= 0) {
                // A task object can appear before the board request has actually
                // started. Require the same task to survive several UI polls
                // before moving the editor behind the reader.
                if (binding.candidateTaskStablePolls < 3) {
                    poll(binding, attempt, elapsedMs + 40);
                    return;
                }
                if (binding.mode == 1 && keepEditorUntilSuccess(binding.postTarget)) {
                    synchronized (binding) {
                        if (attempt != binding.attempt || !binding.waiting || binding.failed) return;
                        binding.waiting = false;
                    }
                    android.util.Log.i(TAG, "Native post task stable in "
                            + taskNames(binding.version)[taskSlot]
                            + "; keeping editor visible for the 5ch/PINK result callback");
                    return;
                }
                boolean moved;
                synchronized (binding) {
                    if (attempt != binding.attempt || !binding.waiting || binding.failed) return;
                    moved = binding.hidden = moveTo(editor, parent);
                    binding.waiting = false;
                }
                if (moved) {
                    String[] names = taskNames(binding.version);
                    android.util.Log.i(TAG, "Native post task stable in " + names[taskSlot]
                            + " (" + binding.candidateTask.getClass().getName()
                            + "); returning to calling screen");
                }
                return;
            }
            if (elapsedMs >= 1200) {
                synchronized (binding) { binding.waiting = false; }
                cancelPendingAttempt(binding);
                android.util.Log.i(TAG, "No native post task detected; keeping editor visible for "
                        + binding.version + " board=" + (isEdgeThread(binding.postTarget) ? "edge" : "other"));
                return; // Validation or a board-specific path that was not recognized: keep the editor visible.
            }
            poll(binding, attempt, elapsedMs + 40);
        }, 40);
    }

    private static int observeNewTask(Object fragment, Binding binding) {
        Object[] current = taskObjects(fragment, binding.version);
        for (int i = 0; i < current.length; i++) {
            if (current[i] != null && current[i] != binding.previousTasks[i]) {
                if (binding.candidateTask == current[i] && binding.candidateTaskSlot == i) {
                    binding.candidateTaskStablePolls++;
                } else {
                    binding.candidateTask = current[i];
                    binding.candidateTaskSlot = i;
                    binding.candidateTaskStablePolls = 1;
                }
                return i;
            }
        }
        binding.candidateTask = null;
        binding.candidateTaskSlot = -1;
        binding.candidateTaskStablePolls = 0;
        return -1;
    }

    private static void cancelPendingAttempt(Binding binding) {
        if (binding.mode != 2) return;
        Activity context = binding.editor.get();
        if (context == null) context = binding.parent.get();
        PendingOwnPostMarks.discard(context, binding.postTarget, binding.submittedBody);
    }

    private static String[] taskNames(String version) {
        return version.contains("191") ? new String[]{"B", "R"}
                : version.contains("226") ? new String[]{"m", "w"}
                : new String[]{"q", "s"};
    }

    private static Object[] taskObjects(Object fragment, String version) {
        // 242 stores the new-thread coroutine in q and the reply task in s.
        String[] names = taskNames(version);
        Object[] values = new Object[names.length];
        if (fragment == null) return values;
        for (int i = 0; i < names.length; i++) {
            try { values[i] = NativeFields.find(fragment.getClass(), names[i]).get(fragment); }
            catch (Throwable ignored) { }
        }
        return values;
    }

    /** ChMate publishes the confirmation to the editor's lifecycle-bound UI, then waits for input. */
    public static void beforeCookiePrompt(Object fragment) {
        Binding binding = BINDINGS.get(fragment);
        if (binding == null) return;
        final int attempt;
        synchronized (binding) {
            if (binding.succeeded || (!binding.waiting && !binding.hidden)) return;
            android.util.Log.i(TAG, "Native cookie/error UI requested; returning setting-2 editor to foreground");
            if (binding.mode == 2) PendingOwnPostMarks.discard(binding.editor.get(), binding.postTarget, binding.submittedBody);
            binding.waiting = false;
            binding.failed = true;
            if (!binding.hidden) return;
            binding.nextReader = null;
            attempt = binding.attempt;
        }
        clearStatusToast(binding.parent.get());
        java.util.concurrent.CountDownLatch ready = new java.util.concurrent.CountDownLatch(1);
        // A return to the reader may already be queued. Bring the editor forward
        // before the native one-shot cookie confirmation is emitted.
        Runnable restoreEditor = () -> {
            Activity editor = binding.editor.get();
            Activity parent = binding.parent.get();
            if (!validParent(editor, parent) || !reopen(editor, parent)) {
                ready.countDown();
                return;
            }
            if (binding.mode == 2) restoreSubmittedDraft(binding);
            synchronized (binding) { binding.hidden = false; }
            awaitCookiePromptEditor(binding, attempt, ready, 0);
        };
        if (Looper.myLooper() == Looper.getMainLooper()) {
            // Do not delay this until after the native callback has already
            // published its lifecycle-bound confirmation UI.
            Activity editor = binding.editor.get();
            Activity parent = binding.parent.get();
            if (validParent(editor, parent) && reopen(editor, parent)) {
                if (binding.mode == 2) restoreSubmittedDraft(binding);
                synchronized (binding) { binding.hidden = false; }
            }
            return;
        }
        MAIN.postDelayed(restoreEditor, 80);
        try {
            ready.await(3, java.util.concurrent.TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private static void awaitCookiePromptEditor(Binding binding, int attempt,
            java.util.concurrent.CountDownLatch ready, int checks) {
        MAIN.postDelayed(() -> {
            Activity editor = binding.editor.get();
            Object fragment = binding.fragment.get();
            if (attempt != binding.attempt || !validParent(editor, binding.parent.get())
                    || fragment == null || checks >= 48) {
                ready.countDown();
                return;
            }
            try {
                if (Boolean.TRUE.equals(fragment.getClass().getMethod("isResumed").invoke(fragment))) {
                    ready.countDown();
                    return;
                }
            } catch (ReflectiveOperationException unavailable) {
                ready.countDown();
                return;
            }
            awaitCookiePromptEditor(binding, attempt, ready, checks + 1);
        }, 50);
    }

    private static final java.util.Map<Object, Integer> CALLBACK_ATTEMPTS =
            java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    public static void registerResultCallback(Object callback) {
        Binding binding = BINDINGS.get(findFragment(callback, 0));
        if (binding != null) synchronized (binding) {
            CALLBACK_ATTEMPTS.put(callback, binding.attempt);
        }
    }

    /** Keep the finished task's cleanup, suppress only cancellation of that completed post. */
    public static Object visibleNativeResult(Object callback, Object result) {
        if (!(result instanceof Exception)) return result;
        String message = failureMessage(result);
        if (!isCancellation(result) && !"キャンセルされました".equals(message)) return result;
        Binding binding = BINDINGS.get(findFragment(callback, 0));
        Integer attempt = CALLBACK_ATTEMPTS.get(callback);
        if (binding != null && attempt != null) synchronized (binding) {
            if (attempt > 0 && attempt == binding.attempt && binding.succeeded) return null;
        }
        return result;
    }

    /** Called by narrowly hooked native failure callbacks, before their error state is displayed. */
    /** Called before native task-result callbacks inspect the result or current Activity state. */
    public static void nativeResult(Object callback, Object result) {
        try {
            Object fragment = findFragment(callback, 0);
            if (fragment == null) {
                android.util.Log.i(TAG, "Native post task result callback entered without editor fragment: callback="
                        + (callback == null ? "null" : callback.getClass().getName())
                        + ", result=" + (result == null ? "null" : result.getClass().getName()));
                return;
            }
            Binding binding = BINDINGS.get(fragment);
            if (binding == null) {
                android.util.Log.i(TAG, "Native post task result callback has no binding: callback="
                        + (callback == null ? "null" : callback.getClass().getName())
                        + ", result=" + (result == null ? "null" : result.getClass().getName()));
                return;
            }
            boolean errorResult = isError(result, binding.version);
            android.util.Log.i(TAG, "Native post task result callback: callback="
                    + (callback == null ? "null" : callback.getClass().getName())
                    + ", result=" + (result == null ? "null" : result.getClass().getName())
                    + ", error=" + errorResult);
            if (binding.mode == 2 && binding.thread != null
                    && isSuccessfulPostResult(result, binding.version)
                    && isCookieConfirmationResult(result, binding.version)) {
                // ChMate also uses its success wrapper for cookie confirmation.
                // Bring the editor back before its lifecycle-bound prompt is shown.
                beforeCookiePrompt(fragment);
                return;
            }
            if (binding.mode == 2 && isSuccessfulPostResult(result, binding.version)) {
                // Do not mark success or refresh here. The original callback below
                // runs ChMate's history and own-post persistence before nativePosted.
                return;
            }
            if (binding.mode == 2 && errorResult) {
                // Let ChMate display its own cookie confirmation or posting error.
                // First restore the composer so its lifecycle-bound UI remains valid.
                beforeCookiePrompt(fragment);
                return;
            }
            // ChMate cancels its lifecycle-bound callback after a successful background post.
            // Treating that cleanup as a posting failure caused the false
            // "キャンセルされました" result after "書き込みました".
            if (binding == null || !isError(result, binding.version)) return;
            nativeFailure(fragment, BePostingError.displayMessage(failureMessage(result)));
        } catch (Throwable error) {
            android.util.Log.w(TAG, "Could not restore editor after native post error", error);
        }
    }

    /** New-thread coroutine failures do not use the reply callback classes. */
    public static void nativeFailure(Object fragment, Object reason) {
        if (reason == null || isCancellation(reason)) return;
        Binding binding = BINDINGS.get(fragment);
        if (binding != null && binding.mode == 2) {
            beforeCookiePrompt(fragment);
            return;
        }
        nativeFailure(fragment, BePostingError.displayMessage(failureMessage(reason)));
    }

    public static void nativeFailure(Object fragment) {
        nativeFailure(fragment, null);
    }

    /** Native inline errors can arrive without the task's terminal callback. */
    static void nativeErrorMessage(Activity editor, CharSequence message) {
        if (editor == null || message == null || message.toString().trim().isEmpty()) return;
        synchronized (BINDINGS) {
            for (Binding binding : BINDINGS.values()) {
                if (binding.editor.get() != editor) continue;
                synchronized (binding) {
                    if (!binding.hidden || binding.succeeded) continue;
                    binding.failed = true;
                    binding.waiting = false;
                    binding.nextReader = null;
                    binding.hidden = false;
                }
                clearStatusToast(binding.parent.get());
                MAIN.post(() -> reopen(editor, binding.parent.get()));
                if (binding.mode == 2) restoreSubmittedDraft(binding);
                if (binding.mode == 2) PendingOwnPostMarks.discard(editor, binding.postTarget, binding.submittedBody);
                return;
            }
        }
    }

    private static void nativeFailure(Object fragment, String detail) {
        Binding binding = BINDINGS.get(fragment);
        if (binding == null) return;
        synchronized (binding) {
            if (binding.succeeded) return;
            FiveChPostingHelp.offer(binding.editor.get(), binding.postTarget, detail);
            if (binding.failed || (!binding.waiting && !binding.hidden)) return;
            binding.failed = true;
            binding.waiting = false;
            binding.nextReader = null;
            if (!binding.hidden) return;
        }
        Activity editor = binding.editor.get();
        Activity parent = binding.parent.get();
        if (binding.mode == 2) restoreSubmittedDraft(binding);
        if (binding.mode == 2) PendingOwnPostMarks.discard(editor, binding.postTarget, binding.submittedBody);
        clearStatusToast(parent);
        if (editor != null && validParent(editor, parent)) {
            RelatedThreads.onBackgroundPostingError(binding.fragment.get(), detail);
            MAIN.postDelayed(() -> showFailureInReader(binding, detail), 80);
        }
    }

    private static void showFailureInReader(Binding binding, String detail) {
        Activity editor = binding.editor.get();
        Activity parent = binding.parent.get();
        if (!validParent(editor, parent)) return;
        String message = "書き込みに失敗しました。入力内容は保持されています。";
        if (detail != null && !detail.isEmpty()) message += "\n\n" + detail;
        try {
            // This dialog is created by the extension, outside the APK call sites
            // instrumented by ExternalBoardAuthPatch. Route its text and lifecycle
            // through the same stopper detector as ChMate's native error dialog.
            CharSequence dialogMessage=RelatedThreads.preparePostingErrorDialog(parent,message);
            android.app.AlertDialog errorDialog=new android.app.AlertDialog.Builder(parent)
                    .setTitle("書き込みエラー")
                    .setMessage(dialogMessage)
                    .setNegativeButton("閉じる", null)
                    .setPositiveButton("投稿画面を開く", (dialog, which) -> reopen(editor, parent))
                    .create();
            errorDialog.show();
            RelatedThreads.onBackgroundPostingErrorDialogShown(errorDialog, binding.fragment.get());
            android.util.Log.i(TAG, "Native post error shown in the reader");
        } catch (Throwable unavailable) {
            android.util.Log.w(TAG, "Could not show post error in the reader", unavailable);
            reopen(editor, parent);
        }
    }

    private static String failureMessage(Object reason) {
        if (!(reason instanceof Throwable)) return null;
        Throwable error = (Throwable) reason;
        String message = error.getLocalizedMessage();
        if (message == null || message.trim().isEmpty()) message = error.getMessage();
        if (message == null) return null;
        message = message.trim().replaceAll("[\\r\\n]+", "\n");
        // Do not put an unbounded server response or HTML document in a UI dialog.
        if (message.length() > 500) message = message.substring(0, 500) + "…";
        return message;
    }

    private static boolean isCancellation(Object reason) {
        if (reason == null) return false;
        for (Class<?> type = reason.getClass(); type != null; type = type.getSuperclass())
            if (type.getName().equals("java.util.concurrent.CancellationException")) return true;
        return false;
    }

    private static Object findFragment(Object object, int depth) {
        if (object == null || depth > 2) return null;
        if (isFragment(object)) return object;
        for (Class<?> type = object.getClass(); type != null && type != Object.class; type = type.getSuperclass()) {
            for (Field field : type.getDeclaredFields()) {
                if ((field.getModifiers() & java.lang.reflect.Modifier.STATIC) != 0) continue;
                try {
                    field.setAccessible(true);
                    Object value = field.get(object);
                    if (isFragment(value)) return value;
                    if (value != null && value.getClass().getName().startsWith("jp.syoboi.a2chMate.feature.resedit")) {
                        Object found = findFragment(value, depth + 1);
                        if (found != null) return found;
                    }
                } catch (Throwable ignored) { }
            }
        }
        return null;
    }

    private static boolean isFragment(Object value) {
        if (value == null) return false;
        for (Class<?> type = value.getClass(); type != null; type = type.getSuperclass())
            if (type.getName().equals("androidx.fragment.app.Fragment")) return true;
        return false;
    }

    private static boolean isError(Object result, String version) {
        if (result instanceof Exception) return !isCancellation(result);
        if (result == null) return false;
        String name = result.getClass().getName();
        if (version.contains("226")) return name.endsWith("Jdk8WithJettyBootPlatformCompanion$write");
        if (version.contains("242")) return name.endsWith("TTAdDislikeToast$IconCompatParcelizer");
        if (!name.equals("o.getMediatedNetwork")) return false;
        try {
            boolean success = NativeFields.find(result.getClass(), "b").getBoolean(result);
            String detail = (String) NativeFields.find(result.getClass(), "e").get(result);
            if (success || detail == null) return false;
            Class<?> json = Class.forName("o.getJsonData", false, result.getClass().getClassLoader());
            Method method = json.getDeclaredMethod("j", String.class);
            method.setAccessible(true);
            return !Boolean.TRUE.equals(method.invoke(null, detail));
        } catch (Throwable ignored) {
            return false; // Fail safe: do not raise the editor for an unclassified result.
        }
    }

    private static boolean isSuccessfulPostResult(Object result, String version) {
        if (result == null) return false;
        String name = result.getClass().getName();
        if (version.contains("242")) return name.endsWith("TTAdDislikeToast$write");
        if (version.contains("226"))
            return name.endsWith("Jdk8WithJettyBootPlatformCompanion$read");
        if (!version.contains("191") || !name.equals("o.getMediatedNetwork")) return false;
        try {
            if (NativeFields.find(result.getClass(), "b").getBoolean(result)) return true;
            String detail = (String) NativeFields.find(result.getClass(), "e").get(result);
            if (detail == null) return false;
            Class<?> json = Class.forName("o.getJsonData", false, result.getClass().getClassLoader());
            Method method = json.getDeclaredMethod("j", String.class);
            method.setAccessible(true);
            return Boolean.TRUE.equals(method.invoke(null, detail));
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean isCookieConfirmationResult(Object result, String version) {
        return postedResponseNumber(result, version) == 0;
    }

    /** -1 means this ChMate result version did not expose a readable response number. */
    private static int postedResponseNumber(Object result, String version) {
        if (result == null) return -1;
        try {
            String field = version.contains("242") ? "d" : "c";
            Object value = NativeFields.find(result.getClass(), field).get(result);
            return value instanceof Number ? ((Number) value).intValue() : -1;
        } catch (Throwable unavailable) {
            android.util.Log.w(TAG, "Could not classify posted response number for " + version, unavailable);
            return -1;
        }
    }

    static boolean blockEditorWhileSending(Activity parent, Object reader) {
        if (parent == null) return false;
        synchronized (BINDINGS) {
            for (Binding binding : BINDINGS.values()) {
                if (binding.parent.get() != parent) continue;
                synchronized (binding) {
                    Activity editor = binding.editor.get();
                    if (binding.hidden && !binding.succeeded && !binding.failed
                            && validParent(editor, parent)) {
                        // A paused native writer may be waiting for an error/Cookie
                        // dialog rather than sending. Let the user reach that writer;
                        // queuing another composer here can leave both waiting forever.
                        binding.nextReader = null;
                        binding.waiting = false;
                        binding.failed = true;
                        binding.hidden = false;
                        clearStatusToast(parent);
                        reopen(editor, parent);
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static void openNextEditor(Binding binding) {
        WeakReference<Object> request;
        synchronized (binding) {
            request = binding.nextReader;
            binding.nextReader = null;
        }
        if (request != null) openNextEditorWhenReady(binding, request, 0);
    }

    private static void showStatusToast(Activity activity, String message) {
        if (activity == null) return;
        Runnable show = () -> {
            if (activity.isFinishing() || activity.isDestroyed()) return;
            Activity previousOwner = statusToastOwner.get();
            if (statusToast != null && (previousOwner == activity || previousOwner == null)) {
                statusToast.cancel();
            }
            statusToastOwner = new WeakReference<>(activity);
            statusToast = android.widget.Toast.makeText(activity, message, android.widget.Toast.LENGTH_SHORT);
            statusToast.show();
        };
        if (Looper.myLooper() == Looper.getMainLooper()) show.run();
        else MAIN.post(show);
    }

    private static void clearStatusToast(Activity activity) {
        Runnable clear = () -> {
            Activity owner = statusToastOwner.get();
            if (activity != null && owner != activity) return;
            if (statusToast != null) statusToast.cancel();
            statusToast = null;
            statusToastOwner = new WeakReference<>(null);
        };
        if (Looper.myLooper() == Looper.getMainLooper()) clear.run();
        else MAIN.post(clear);
    }

    private static void openNextEditorWhenReady(Binding binding, WeakReference<Object> request, int checks) {
        MAIN.postDelayed(() -> {
            Activity parent = binding.parent.get();
            Activity editor = binding.editor.get();
            Object reader = request.get();
            if (reader == null || parent == null || parent.isFinishing() || parent.isDestroyed()
                    || ExternalBoardAuth.activity(reader) != parent) return;
            if (editor != null && !editor.isDestroyed()) {
                if (checks < 300) openNextEditorWhenReady(binding, request, checks + 1);
                return;
            }
            try {
                if (!parent.hasWindowFocus() || !Boolean.TRUE.equals(reader.getClass().getMethod("isResumed").invoke(reader))) return;
                String url = NativeThreadContext.url(NativeThreadContext.board(reader, binding.version), binding.version, 0);
                if (!sameThread(binding.thread, url) || url == null) return;
                Intent intent = new Intent(Intent.ACTION_SENDTO, android.net.Uri.parse(url))
                        .setClassName(parent.getPackageName(), "jp.syoboi.a2chMate.activity.ResEditActivity$Dialog");
                parent.startActivity(intent);
            } catch (Exception error) {
                android.util.Log.w(TAG, "Next post editor unavailable", error);
            }
        }, 100);
    }

    private static boolean moveTo(Activity editor, Activity parent) {
        try {
            if (!validParent(editor, parent)) return false;
            Intent intent = new Intent(editor, parent.getClass()).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
            editor.startActivity(intent);
            return true;
        } catch (Throwable error) {
            android.util.Log.w(TAG, "Could not return to the calling screen", error);
            return false;
        }
    }

    private static boolean reopen(Activity editor, Activity parent) {
        try {
            if (!validParent(editor, parent)) return false;
            parent.startActivity(new Intent(parent, editor.getClass()).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT));
            android.util.Log.i(TAG, "Native post error returned to the editor");
            return true;
        } catch (Throwable error) {
            android.util.Log.w(TAG, "Could not reopen editor after post error", error);
            return false;
        }
    }

    static void migrateSetting(android.content.SharedPreferences preferences) {
        if (preferences.getBoolean("backgroundPostingOptInMigrationV1", false)) return;
        preferences.edit().putBoolean("backgroundPostingOptInMigrationV1", true).apply();
    }

    private static boolean enabled(Activity activity) {
        try { return SettingsProfiles.prefs(activity).getBoolean(ENABLED, false); }
        catch (Throwable ignored) { return false; }
    }

    private static boolean enabledV2(Activity activity) {
        try { return SettingsProfiles.prefs(activity).getBoolean(ENABLED_V2, false); }
        catch (Throwable ignored) { return false; }
    }

    private static boolean enabledV3(Activity activity) {
        try { return SettingsProfiles.prefs(activity).getBoolean(ENABLED_V3, false); }
        catch (Throwable ignored) { return false; }
    }

    private static int postingMode(Activity activity, String target) {
        boolean supported = supportsNewPostingModes(target);
        if (supported && enabledV3(activity)) return 3;
        if (supported && enabledV2(activity)) return 2;
        return enabled(activity) ? 1 : 0;
    }

    private static boolean modeEnabled(Activity activity, int mode) {
        if (mode == 3) return enabledV3(activity);
        if (mode == 2) return enabledV2(activity);
        return mode == 1 && enabled(activity);
    }

    private static void restoreSubmittedDraft(Binding binding) {
        EditText body = binding.body.get();
        String submitted = binding.submittedBody;
        if (body == null || submitted == null || submitted.isEmpty()) return;
        Runnable restore = () -> {
            if (body.getText().length() == 0) {
                body.setText(submitted);
                body.setSelection(body.length());
                persistDraft(binding);
            }
        };
        if (Looper.myLooper() == Looper.getMainLooper()) restore.run(); else MAIN.post(restore);
    }

    private static void persistDraft(Binding binding) {
        Object fragment = binding.fragment.get();
        if (fragment == null) return;
        try { fragment.getClass().getMethod("haiagaruSaveExternalDraft").invoke(fragment); }
        catch (ReflectiveOperationException error) {
            android.util.Log.w(TAG, "Submitted draft persistence unavailable", error);
        }
    }

    private static boolean supported(String version) {
        return "0.8.10.191 dev".equals(version) || "0.8.10.226 dev".equals(version)
                || "0.8.10.242 dev".equals(version);
    }

    private static boolean isEditor(Activity activity) {
        return activity.getClass().getName().contains("ResEditActivity");
    }

    private static boolean validParent(Activity editor, Activity parent) {
        if (editor == null || parent == null || editor == parent) return false;
        try {
            return !editor.isFinishing() && !editor.isDestroyed() && !parent.isFinishing()
                    && !parent.isDestroyed() && editor.getTaskId() == parent.getTaskId();
        } catch (Throwable ignored) { return false; }
    }

    private BackgroundPostingUi() { }
}
