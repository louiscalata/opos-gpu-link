package os.opos.launcher;

import android.animation.AnimatorListenerAdapter;
import android.animation.ArgbEvaluator;
import android.animation.LayoutTransition;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.app.NotificationManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.ClipData;
import android.content.ClipDescription;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Point;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.Rect;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.text.Editable;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.SpannableString;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.style.BackgroundColorSpan;
import android.text.style.CharacterStyle;
import android.text.style.ForegroundColorSpan;
import android.text.style.AbsoluteSizeSpan;
import android.text.style.TypefaceSpan;
import android.text.style.UpdateAppearance;
import android.util.TypedValue;
import android.view.Display;
import android.view.DragEvent;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.Choreographer;
import android.view.View;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.view.TouchDelegate;
import android.view.VelocityTracker;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.view.WindowInsets;
import android.view.Window;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.animation.DecelerateInterpolator;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.BaseInputConnection;
import android.view.inputmethod.InputMethodManager;
import android.provider.Settings;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.ScrollView;
import android.widget.HorizontalScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.Objects;
import java.util.Set;
import java.text.DateFormat;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.net.HttpURLConnection;
import java.net.URL;
import java.io.InputStream;
import java.io.ByteArrayOutputStream;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

import os.opos.launcher.SettingsPcState.Connection;

/** Native models screen. The phone-local OPOS service owns answers, trust and link state. */
public final class MainActivity extends Activity {
    private static final long LINK_STATUS_HOLD_MS = 3500;
    private static final int BACK_ISSUE_TIMING_MIN_DP = 140;
    private static final int BACK_ISSUE_ARCHIVE_MIN_DP = 200;
    private static final int BACK_ISSUE_SUMMARY_MIN_DP = 100;
    private static final long BAND_SETTLE_DELAY_MS = 120;
    // The newspaper masthead is a display mark, larger than card headings.
    private static final int MASTHEAD_DISPLAY_SP = 34;
    // The collapsed masthead remains a display mark within the narrow header.
    private static final int COLLAPSED_MASTHEAD_SP = 20;
    // Elapsed time is the card's display number, kept large for a quick comparison.
    private static final int ELAPSED_DISPLAY_SP = 28;
    private static final String PREF_UNRESOLVED_ASK = "ask_post_unresolved";
    private static final String PREF_UNRESOLVED_ASK_AT = "ask_post_unresolved_at";
    private static final String PREF_ASK_BASELINE = "ask_post_baseline";
    /** Static so a rebuilt activity retires a Send still in flight from the one it replaced. */
    private static final SendState.MarkerOwner ASK_MARKER_OWNER = new SendState.MarkerOwner();
    // An ambiguous response keeps its comparison baseline across a fold in this process.
    private static PendingAsk retainedUncertainAsk;
    private static long retainedUncertainToken;
    private static long retainedUncertainOwner;
    /** Admitted answer actions outlive a rebuilt activity; only this worker uses SEND_CLIENT. */
    private static final ExecutorService ANSWER_NETWORK = Executors.newSingleThreadExecutor();
    private static final ExecutorService TURN_MEMORY_IO = Executors.newSingleThreadExecutor();
    private static final FollowUpPreparation FOLLOW_UP_PREPARATION = new FollowUpPreparation(
            TURN_MEMORY_IO, new Handler(Looper.getMainLooper())::post);
    private static TurnMemory turnMemory;
    private static final AiClient SEND_CLIENT = new AiClient();
    private static final AskLane<SendOutcome> SEND_LANE = new AskLane<>(
            ANSWER_NETWORK, new Handler(Looper.getMainLooper())::post);
    private record LaneAction(String retryPane, String previousId, String automaticQuestion,
            JSONObject snapshot, String problem, boolean definiteFailure, boolean waitingForId,
            long cableGeneration) {}
    private static final AskLane<LaneAction> ACTION_LANE = new AskLane<>(
            ANSWER_NETWORK, new Handler(Looper.getMainLooper())::post);
    private static volatile boolean resumed;
    /** Kept only across a layout-family recreate, so a fold does not blank the newspaper. */
    private record RetainedPage(JSONObject snapshot, PostureContinuity continuity, RetainedNotes notes,
                                boolean offline, FoldingWindow.State folding) {}
    private record RetainedNotes(String notebookId, String noteId, boolean pageOpen,
                                 String title, String body, int titleStart, int titleEnd,
                                 int bodyStart, int bodyEnd, boolean titleFocused, boolean bodyFocused,
                                 RewriteDraft rewrite, NotebookStore.Note pendingDelete, long deleteAt,
                                 AppliedRewrite appliedRewrite) {}
    private record AppliedRewrite(String notebookId, String noteId, RewriteUndo undo, long expiresAt) {}
    private record RewriteDraft(String source, String result, RewriteRequest.Mode mode,
                                RewriteRequest.Shape shape, boolean preview, PanelRewrite work) {}
    private record CorrectionEditor(AlertDialog dialog, String notebookId, EditText wrong, EditText right) {}
    private RetainedPage retainedPage;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService network = Executors.newSingleThreadExecutor();
    private final ExecutorService rewriteNetwork = Executors.newSingleThreadExecutor();
    private Future<?> rewriteFuture;
    private PanelRewrite panelRewrite;
    private boolean rewritePreviewReady;
    private final Runnable checkPanelRewrite = this::finishPanelRewrite;
    private final AtomicReference<HttpURLConnection> rewriteConnection = new AtomicReference<>();
    private final AtomicBoolean rewriteCancelled = new AtomicBoolean();
    private final AiClient client = new AiClient();
    private final PhoneServiceConnection phoneConnection = new PhoneServiceConnection(
            this, PhoneServiceStartup.INSTANCE, new PhoneServiceConnection.Host() {
                @Override public void schedule(long delayMs) { MainActivity.this.schedule(delayMs); }
                @Override public void probePhonePort() { MainActivity.this.probePhonePort(); }
                @Override public void checkApi() { refreshPhoneApi(); }
                @Override public void showApiUnavailable() {
                    if (reachable) phoneStartupFailed(0);
                }
                @Override public void showStatus(int message) { showPhoneStartupStatus(message); }
                @Override public void showFailure(int detail) { phoneStartupFailed(detail); }
                @Override public void requestPermissions(String[] permissions, int requestCode) {
                    MainActivity.this.requestPermissions(permissions, requestCode);
                }
            });
    private int phoneStartupDetail;
    private final AskRecoveryPolicy askRecovery = new AskRecoveryPolicy();
    private final AnswerTimingPolicy answerTiming = new AnswerTimingPolicy();
    private final Runnable poll = this::refresh;
    private final AskLane.Listener<SendOutcome> sendListener = this::onSendOutcome;
    private final AskLane.Listener<LaneAction> actionListener = this::onLaneAction;
    private long laneActionGeneration;
    private static final CableSnapshotState CABLE_SNAPSHOTS = new CableSnapshotState();
    private final Runnable coverResultsCheck = this::ensureCoverResultsArea;
    private final Map<String, Long> answerStarts = new HashMap<>();
    private final Map<TextView, String> pcLabelledViews = new java.util.WeakHashMap<>();
    private Typography typography;
    private ReaderTextStyle readerTextStyle;
    private UiSettings uiSettings;
    private UiPalette palette = new UiPalette(UiPalette.Theme.DARK);
    private Dialog settingsDialog;
    private View settingsPage;
    private Runnable pendingNotesDrag;
    private float notesDragDownX, notesDragDownY;
    private boolean notesDragActive;
    private String suppressArticleClick;
    private final Map<String, Long> answerDurations = new HashMap<>();
    private final Map<String, Long> answerFinishedAt = new HashMap<>();
    private final Map<String, String> retriedPreviousIds = new HashMap<>();
    private final Map<String, String> latestRequestIds = new HashMap<>();
    private final Map<String, String> previousAnswerIds = new HashMap<>();
    private final Map<String, PaneViews> paneViews = new LinkedHashMap<>();
    // Per-lane Retry: stall detection, one button per card, and a rebind after an uncertain POST.
    private final LaneHealth laneHealth = new LaneHealth();
    private final Map<String, Button> laneRetryButtons = new HashMap<>();
    private final Map<String, Boolean> laneRetryReady = new HashMap<>();
    private final Map<String, String> laneRetryRebind = new HashMap<>();
    private final Map<String, Long> laneRetryStarts = new HashMap<>();
    private final Map<View, NewspaperLayoutDecision.RevealOnce> revealStates = new IdentityHashMap<>();
    private final Map<View, ValueAnimator> laneStrokeAnimations = new IdentityHashMap<>();
    private final List<String> paneOrder = new ArrayList<>();
    private final List<String> displayedPanes = new ArrayList<>();
    private final MenuState menuState = new MenuState();
    private final Set<String> latestRequestedPanes = new HashSet<>();
    private final BroadcastReceiver cableReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (!LinkWatcherService.ACTION_CABLE_CHANGED.equals(intent.getAction())) return;
            Boolean observed = designCable != null ? designCable
                    : intent.hasExtra(LinkWatcherService.EXTRA_CONNECTED)
                    ? intent.getBooleanExtra(LinkWatcherService.EXTRA_CONNECTED, false)
                    : LinkWatcherService.cableConnected(context);
            if (!CABLE_SNAPSHOTS.observe(observed)) return;
            awaitingReplugSnapshot = observed;
            cableConnected = observed;
            laneHealth.observeCable(observed, SystemClock.elapsedRealtime());
            if (!observed) {
                lastGoodPcAtMs = 0;
                lastPcLiveAtMs = 0;
                pausedAfterFreshSnapshot = false;
                for (String pane : paneNames(snapshot)) {
                    if (!PaneKeys.pc(pane)) continue;
                    JSONObject answer = answerOf(snapshot, pane);
                    if (open(answer)) answerTiming.observe(pane,
                            answer.optString("state"), answer.optString("id"), observed,
                            SystemClock.elapsedRealtime());
                }
            }
            renderStatus();
            renderAnswers(true);
            updateButtons();
            schedule(0);
        }
    };

    private View screen, pairing, pairingClosed;
    private ScrollView resultsScroll;
    private final Runnable settleDeviceBand = this::clearDeviceBand;
    private final PageScrollAnchor.Reader pageReader = new PageScrollAnchor.Reader();
    private LinearLayout header, answers, leftColumn, rightColumn,
            noSelectionCard;
    private TextView noSelectionMessage;
    private Button noSelectionButton;
    private TextView bigMasthead;
    private LinearLayout mastheadBlock;
    private int expandedMastheadHeightPx;
    private LinearLayout columns;
    private LinearLayout resultsContent;
    private LinearLayout notesCard, notesDock, notesTabRow, notesTab, bottomDock;
    private List<NewspaperSummary.Lane> timingLanes;
    /** Race headline under the rows of the timing card ("Fastest: MacBook · 28.4 s"). */
    /** One animator draws every on-screen live line; text is never reset on a frame. */
    private ValueAnimator workingAnimator;
    private final ArrayList<PaneViews> animatedWorking = new ArrayList<>();
    private final Rect workingViewport = new Rect();
    private final Rect workingBounds = new Rect();
    private TextView heatMeter, batteryNotice;
    private final BroadcastReceiver batteryReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            showBattery(intent);
        }
    };
    private final DatelineClock datelineClock = new DatelineClock();
    private final BroadcastReceiver dayReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            refreshEditionDate();
        }
    };
    private TextView cableBannerTitle, cableBannerBody;
    private LinearLayout cableBanner;
    private Button connectionHelp;
    private LinearLayout deviceBand, devicePhone, deviceComputer;
    private TextView columnHeadingPhone, columnHeadingComputer;
    private DeviceBandLine frontDeviceBand;
    private TextView devicePhoneKicker, devicePhoneName, deviceComputerKicker,
            deviceComputerName, deviceLink;
    private DeviceLayoutPolicy.LinkState deviceLinkState = DeviceLayoutPolicy.LinkState.WAITING;
    private PowerManager.OnThermalStatusChangedListener heatListener;
    private boolean heatRegistered;
    private int heatStatus = -1;
    private TextView notesTabLabel;
    private FrameLayout notesPageRoot;
    private LinearLayout notesPageHeader;
    private boolean notesPageEditor;
    private boolean syncingNoteText;
    private long noteTextRevision;
    private boolean emptyNoteCleanupComplete;
    private Object notesBackCallback;
    private final NoteUndoQueue<NotebookStore.Note> noteUndoQueue = new NoteUndoQueue<>();
    private TextView noteUndoBar;
    private long noteDeleteAt;
    private AppliedRewrite appliedRewrite;
    private final Runnable hideRewriteUndo = () -> {
        appliedRewrite = null;
        if (noteUndoBar != null) noteUndoBar.setVisibility(View.GONE);
    };
    private final Runnable commitNoteDelete = this::commitPendingNoteDelete;
    private FrameLayout rewritePanel;
    private View rewriteReturnFocus;
    private RewriteRequest.Mode rewriteMode = RewriteRequest.Mode.TIDY;
    private RewriteRequest.Shape rewriteShape = RewriteRequest.Shape.PROSE;
    private String rewriteSource = "", rewriteResult = "";
    private String rewriteNoteId = "", rewriteNotebookId = "";
    private long rewriteSourceRevision;
    private String rewritePanelSource = "", rewritePanelNoteId = "", rewritePanelNotebookId = "";
    private long rewritePanelSourceRevision;
    private TextView rewriteProgressLine;
    private LinearLayout rewriteActions;
    private Button noteRewriteAction, noteSaveAction;
    private LinearLayout notesPanes, notesDetail;
    private TextView notesDetailEmpty;
    private NotesSheet.State notesSheetState = NotesSheet.State.COLLAPSED;
    private boolean frontPageEnabled;
    private OneLineMasthead frontMasthead;
    private TextView foldStatus;
    private LinearLayout foldSpine;
    private ScrollView foldLedgerScroll;
    private ScrollView foldReadingScroll;
    private LinearLayout foldReadingSplit;
    private View foldGutter;
    private String readingLane = "";
    private LinearLayout foldHistory;
    private final FoldingWindow foldingWindow = new FoldingWindow();
    private FoldingWindow.State foldingState = FoldingWindow.UNKNOWN;
    private WindowSizeClass.Split windowSplit;
    private boolean hasHingeSensor;
    private int contentWidthDp;
    private DeviceProfile.Kind panel;
    private FormFactorLayoutPolicy.Result formFactor;
    private TextView frontDateline;
    private ScoreboardView frontScoreboard;
    private LinearLayout flipCoverPanel;
    private TextView flipCoverLabel, flipCoverBody;
    private Button flipCoverRetry;
    private String flipCoverFullBody = "";
    private FlipLedgerPolicy.CoverBudget flipCoverBudget;
    private final FlipCoverUpdateGate flipCoverUpdateGate = new FlipCoverUpdateGate();
    private String flipCoverPane = "";
    private LayoutPreference layoutPreference;
    private DisplayLayoutSlot displayLayoutSlot;
    private BusSpineLayout busSpine;
    private final Runnable busFrame = () -> updateBusFrames(true);
    private boolean busFramePosted;
    private String coverExcerptPane = "";
    private ThumbBar frontThumbBar;
    /** The full report; the dock shows it as rows fitted to its width. */
    /** Dock rows below the whole lines shown, counted in the heading. */
    private ValueAnimator notesSheetAnimator;
    private Choreographer.FrameCallback notesSpringCallback;
    private float notesSpringPos;
    private float notesSpringVel;
    private float notesSpringTarget;
    private long notesSpringLastFrameNs;
    private int insetLeft, insetTop, insetRight, insetBottom;
    private boolean notesSheetDragging;
    private boolean notesConfirming;
    private float notesSheetDownY;
    private int notesSheetStartHeight;
    private VelocityTracker notesSheetVelocity;
    private TextView smallMasthead, dateline, compactLaneStatus;
    private EditText prompt;
    private LinedNotesEditText notes;
    private LinearLayout noteEditorForm;
    private LinearLayout coverEditorActions;
    private boolean notesImeVisible;
    private TextView noteEditorError;
    private EditText noteTitleInput;
    private Button send, stop, retry, reconnect, resetAsk, info, settings, allow, deny, reopen;
    private TextView resetAskCopy;
    private TextView status, error, pairingText, pairingCode, pairingCountdown;
    private QuestionHeadlineView question;
    private TextView composerNotice;
    private int pairingSeconds = -1;
    private int lastPairingSeconds = -1;
    private long lastPairingSecondsAtMs;
    private String lastPairingCode = "", rejectedPairingCode = "";
    private boolean pairingTimedOut;
    private String pairingActionMessage = "";
    private boolean pairingActionError;
    private final PairingFailure pairingFailure = new PairingFailure();
    private int lastPairingProblem;
    private TextView phoneState, phoneAnswer, gpuHeading, gpuState, gpuAnswer;
    private String historyTiming = "";
    private String historyElapsed = "—";
    private TextView
            expandedState, expandedWorkingCount,
            expandedStatus, expandedTitle, expandedByline;
    private final WorkingSpans expandedWorkingSpans = new WorkingSpans();
    private boolean expandedWorkingAnimated;
    private ScrollView expandedScroll;
    private Button expandedSaveToNotes;
    private Button expandedFollowUp;
    private Button focusFollowUpSource;
    private HistoryStore.Issue followUpAnchor;
    private String followUpPane = "";
    private String followUpNotebookId = "";
    private FollowUpContext.Source followUpSource = FollowUpContext.Source.CHAIN;
    private final FollowUpPreparation.Listener followUpPackListener = this::finishFollowUpPack;
    private boolean followUpConnectionChecked;
    private String latestFollowUpId = "";
    private FollowUpSubmission latestFollowUp;
    private AnswerBlocksView expandedBlocks;
    private NewspaperLayoutDecision.FollowTail expandedFollow;
    private boolean expandedTouching;
    private boolean expandedWasPaused;
    private float expandedTouchY;
    private boolean expandedUserScrolled, expandedProgrammaticScroll, expandedWasDone;
    private Dialog articleDialog;
    private final ExpandedReaderSaveGate readerSaveGate = new ExpandedReaderSaveGate();
    private String expandedPane;
    private long questionStartedAtMs;
    private long overallElapsedMs = -1;
    private boolean initialRevealDone;
    private boolean reduceMotionEnabled;
    /** Focused editor: the ask field lifted above a dimmed page, keyboard-aware. */
    private final ComposeFocusState composeFocus = new ComposeFocusState();
    private FrameLayout focusLayer;
    private View focusScrim;
    private LinearLayout focusCard;
    private TextView focusLabel, focusError;
    private LinearLayout focusRow;
    private SendEditText focusEditor;
    private Button focusClose, focusSend;
    private Boolean focusStopMode;
    private ValueAnimator focusMotion;
    private float focusFraction;
    private final Rect focusSource = new Rect();
    /** Android 10 keyboard reading: the visible display frame and the window's screen origin. */
    private final Rect focusVisibleFrame = new Rect();
    private final int[] focusRootOnScreen = new int[2];
    private final int[] focusLocation = new int[2];
    private boolean focusImeVisible;
    /** Android 10: the posted keyboard readings and whether a resize unsettled them. */
    private final Api29ImeSettle focusImeSettle = new Api29ImeSettle();
    /** Lines the inline error line got at the last layout; 0 when it is hidden for lack of room. */
    private int focusErrorLines;
    /** The error line's heights by line count, measured once per layout (focusErrorHeights). */
    private int[] focusErrorHeightsPx;
    /** The page's own keyboard state (screen insets), for the dock rule while typing. */
    private boolean pageImeVisible;
    /** An inline error is set on the open editor (it may be hidden when no line fits). */
    private boolean focusErrorWanted;
    private int focusInsetTop, focusInsetBottom, focusInsetLeft, focusInsetRight;
    /** android.window.OnBackInvokedCallback on API 33+, kept untyped for API 29 class loading. */
    private Object focusBackCallback;
    private float lastCollapseFraction = -1f;
    private JSONObject snapshot;
    private Dialog infoDialog;
    private Connection infoPcConnection = Connection.UNKNOWN;
    private Dialog modelSelectionDialog, historyDialog, backIssueDialog;
    private Dialog quitProgressDialog;
    private final List<Dialog> openAlerts = new ArrayList<>();
    private PageScrollAnchor.Restore pageRestore;
    private final SendState sendState = new SendState();
    private PopupWindow menuPopup;
    private LaneSelection laneSelection;
    private HistoryStore historyStore;
    private NotebookChats notebookChats;
    private NotebookMemory notebookMemory;
    private NotebookCorrections notebookCorrections;
    private CorrectionEditor correctionEditor;
    private NotebookTabs.Tab notebookTab = NotebookTabs.Tab.NOTES;
    private LinearLayout notebookTabRow;
    private AlertDialog notebookMemoryDialog;
    private AlertDialog noteActionDialog;
    private NoteActions.EditDraft noteActionDraft;
    private EditText noteActionInput;
    private EditText notebookMemoryEditor;
    private String notebookMemoryEditorId;
    private NotebookStore notebookStore;
    private String activeNotebookId = NotebookMigration.DEFAULT_NOTEBOOK_ID;
    private LinearLayout notebookControls, notebookList, notebookHeaderRow, notebookToolbarRow;
    private ScrollView notesNotebookScroll, notebookRowsScroll;
    private FrameLayout notesListViewport;
    private ViewGroup.LayoutParams dockNotebookRowsParams;
    private TimelineRailView notebookRail;
    private List<NotebookTimeline.Item> notebookRailItems = Collections.emptyList();
    private final List<String> notebookRailRowIds = new ArrayList<>();
    private final List<View> notebookRailRows = new ArrayList<>();
    private NotebookTimeline.Item pendingRailJump;
    private int pendingNotebookScrollY = -1;
    private int[] notebookRailRowTops = new int[0];
    /** Chats the timeline rail shows next to the notes; null while the rail is not built. */
    private List<NotebookChats.Entry> notebookRailChats = null;
    private final ViewTreeObserver.OnGlobalLayoutListener layoutNotebookRail = this::layoutNotebookRail;
    private Map<String, HistoryStore.Issue> notebookChatHistory;
    private boolean notebookChatHistoryLoaded;
    private Button notebookPickerButton, addNotebookButton, addNoteButton, rewriteButton;
    private HorizontalScrollView notebookTimelineStrip;
    private LinearLayout notebookTimelineTicks;
    private AlertDialog rewriteProgress;
    private TextView notebookTimeline;
    private String notebookTimelineFullLabel;
    private int selectedNoteIndex;
    private String activeNoteId = "";
    private final NoteIdGenerator noteIds = new NoteIdGenerator();
    private final Map<String, NotebookStore.Note> noteCache = new HashMap<>();
    private final NoteSaveQueue<NotebookStore.Note> noteSaveQueue = new NoteSaveQueue<>();
    private final Runnable noteSaveFlush = this::flushPendingNoteSave;
    private final Map<String, TextView[]> noteRowLabels = new HashMap<>();

    private static final int SEARCH_RESULT_LIMIT = 50;
    private boolean legacyMigrationComplete;
    private LinearLayout modelRows;
    private LinearLayout historyRows;
    private ScrollView historyScroll;
    private EditText historySearchInput;
    private HorizontalScrollView historyTopicChipScroll;
    private LinearLayout historyTopicChipRow;
    private List<SearchPresenter.HistoryRow> lastHistorySearchRows;
    private HorizontalScrollView notebookTopicChipScroll;
    private LinearLayout notebookTopicChipRow;
    private List<NotebookStore.Note> latestNotebookRows = Collections.emptyList();
    private String renderedNotebookScope = "";
    private final TopicChipRow topicChipRow = new TopicChipRow();
    private final TopicGroupsCache topicGroupsCache = new TopicGroupsCache();
    private final AtomicLong historyTopicRequestId = new AtomicLong();
    private final AtomicLong notebookTopicRequestId = new AtomicLong();
    private final DebouncedSearch<List<SearchPresenter.HistoryRow>> historySearch =
            new DebouncedSearch<>(searchScheduler(), TURN_MEMORY_IO, handler::post);
    private final DebouncedSearch<SearchPresenter.NotebookSearchResult> notebookSearch =
            new DebouncedSearch<>(searchScheduler(), TURN_MEMORY_IO, handler::post);
    private TextView modelSelectionNotice;
    private final List<String> modelRowPanes = new ArrayList<>();
    private final Map<String, TextView> modelReadyHints = new HashMap<>();
    private final Map<String, TextView> modelToggles = new HashMap<>();
    private final Map<String, TextView> modelLabels = new HashMap<>();
    private final Map<String, TextView> modelMetaViews = new HashMap<>();
    private boolean displayPinned, quitting, stopWaitingForId;
    private boolean foldRestored;
    private String archivedIssueId = "";
    private String pendingRefreshSourceId = "";
    private String pendingRefreshQuestion = "";
    private String suppressedIssueId = "";
    private Boolean cableConnected;
    private String latestQuestion = "";
    private boolean revealSubmittedQuestion;
    private String latestNotebookId = NotebookMigration.DEFAULT_NOTEBOOK_ID;
    private String lastSubmittedQuestion = "";
    private String askNotebookId = "";
    private boolean revealCoverRun;
    private double latestAskedSeconds;
    private long lastGoodPcAtMs;
    private long lastPcLiveAtMs;
    private long latestRequestAtWallMs;
    private long latestRequestAtElapsedMs;
    private long draftRevision;
    private long draftSendToken;
    private long clearedDraftRevision = -1;
    private String clearedDraft = "";
    private boolean visible, polling, acting, reachable, offline, compactLayout, compactImeVisible,
            landscapeLayout;
    // Galaxy Z Flip cover screen (748x720 px, about 374x360 dp): see CoverScreenPolicy.
    private CoverScreenPolicy.Mode layoutMode = CoverScreenPolicy.Mode.FULL;
    private boolean coverMode;
    private boolean coverCompactMasthead;
    private Button pendingCoverRetryReveal;
    private int pendingCoverRetryScrollY;
    private String coverCancelledAnswerId = "";
    private boolean coverDockFitDirty;
    private List<String> coverShown = new ArrayList<>();
    /** Lane cards mounted by the last arrangeArticles(): the cover's pick or the inner page. */
    private final List<String> mountedPanes = new ArrayList<>();
    private TextView coverMore;
    private boolean recreating;
    private long coverInteractionMs;
    private boolean awaitingReplugSnapshot;
    private boolean pausedAfterFreshSnapshot;
    private PendingAsk pendingAsk;
    private long pendingAskToken;
    private boolean pairingPending;
    /** The configuration last handled, to tell a hardware-keyboard-only change apart. */
    private Configuration shownConfig;

    private static final class PendingAsk {
        final JSONObject before;
        final JSONArray requested;
        final String question, draft, requestEpoch;
        String notebookId;
        final long startedAtMs, submittedAtWallMs, draftRevision;
        final boolean retrying;
        final AskRecoveryPolicy.Attempt attempt;
        boolean bound;

        PendingAsk(JSONObject before, JSONArray requested, String question,
                   long startedAtMs, long submittedAtWallMs, boolean retrying,
                   String draft, long draftRevision, String requestId, String requestEpoch,
                   String notebookId) {
            this.before = before;
            this.requested = requested;
            this.question = question;
            this.startedAtMs = startedAtMs;
            this.submittedAtWallMs = submittedAtWallMs;
            this.retrying = retrying;
            this.draft = draft;
            this.requestEpoch = requestEpoch;
            this.notebookId = notebookId;
            this.draftRevision = draftRevision;
            List<String> panes = new ArrayList<>();
            for (int i = 0; i < requested.length(); i++) panes.add(requested.optString(i));
            this.attempt = new AskRecoveryPolicy.Attempt(
                    question, panes, askAnswers(before, requested), requestId);
        }

        static PendingAsk fromRecord(AskRecoveryRecord record, int currentBoot)
                throws JSONException {
            JSONObject before = new JSONObject();
            JSONArray models = new JSONArray();
            JSONArray requested = new JSONArray();
            for (Map.Entry<String, AskRecoveryPolicy.Answer> entry : record.attempt.before.entrySet()) {
                String pane = entry.getKey();
                AskRecoveryPolicy.Answer value = entry.getValue();
                JSONObject answer = new JSONObject().put("id", value.id)
                        .put("question", value.question).put("asked", value.asked)
                        .put("state", value.state);
                JSONObject view = new JSONObject().put("answer", answer);
                if (PaneKeys.extra(pane)) models.put(view.put("pane", pane));
                else before.put(pane, view);
                requested.put(pane);
            }
            before.put("models", models);
            long started = record.bootCount >= 0 && record.bootCount == currentBoot
                    && record.startedAtMs <= SystemClock.elapsedRealtime()
                    ? record.startedAtMs : 0;
            return new PendingAsk(before, requested, record.attempt.question, started,
                    record.submittedAtWallMs, record.retrying, null, -1,
                    record.attempt.requestId, "", "");
        }
    }

    private static final class SendOutcome {
        final PendingAsk ask;
        final long markerOwner;
        final JSONObject updated, refreshed;
        final Exception failure;
        final long cableGeneration;

        private SendOutcome(PendingAsk ask, long markerOwner, JSONObject updated,
                            JSONObject refreshed, Exception failure, long cableGeneration) {
            this.cableGeneration = cableGeneration;
            this.ask = ask;
            this.markerOwner = markerOwner;
            this.updated = updated;
            this.refreshed = refreshed;
            this.failure = failure;
        }

        static SendOutcome post(JSONObject body, PendingAsk ask, long markerOwner, long cableGeneration) {
            try {
                return new SendOutcome(ask, markerOwner, SEND_CLIENT.post(body), null, null, cableGeneration);
            } catch (IOException | JSONException | RuntimeException failure) {
                JSONObject refreshed = failure instanceof AiClient.NotDispatchedException
                        ? ((AiClient.NotDispatchedException) failure).refreshed : null;
                if (!confirmedNotStarted(failure, ask)) {
                    try {
                        refreshed = SEND_CLIENT.getSnapshot();
                    } catch (IOException | JSONException | RuntimeException ignored) {
                        // The POST may still have reached the phone. Later polls can reconcile it.
                    }
                }
                return new SendOutcome(ask, markerOwner, null, refreshed, failure, cableGeneration);
            }
        }
    }

    private static boolean confirmedNotStarted(Throwable failure, PendingAsk submitted) {
        if (failure instanceof AiClient.NotDispatchedException) return true;
        if (!(failure instanceof AiClient.ApiException)) return false;
        AiClient.ApiException refusal = (AiClient.ApiException) failure;
        return SendState.confirmedNotStarted(refusal.status, refusal.requestIdVersion,
                refusal.requestNotStarted, refusal.requestId, submitted.attempt.requestId,
                refusal.requestEpoch, submitted.requestEpoch);
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        phoneConnection.restorePermissionPending(state != null && state.getBoolean("termux_permission_pending"));
        loadUiStrings();
        loadDesignPreview(getIntent());
        if (state != null) notebookTab = NotebookTabs.restore(state.getString("notebook_tab"));
        shownConfig = new Configuration(getResources().getConfiguration());
        getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        ComputerWords.restore(getPreferences(MODE_PRIVATE).getString("computer_noun", ComputerWords.COMPUTER));
        setContentView(R.layout.models);
        SharedPreferences preferences = getPreferences(MODE_PRIVATE);
        layoutPreference = new LayoutPreference(preferences);
        pcLabelStatic(findViewById(android.R.id.content), new int[][]{
                {R.id.pairing_disclosure, R.string.pairing_disclosure}});
        uiSettings = new UiSettings(new UiSettings.Store() {
            @Override public String get(String key, String fallback) {
                return preferences.getString(key, fallback);
            }
            @Override public void put(String key, String value) {
                preferences.edit().putString(key, value).apply();
            }
        });
        laneSelection = new LaneSelection(new LaneSelection.Store() {
            @Override public boolean contains(String key) { return preferences.contains(key); }
            @Override public boolean get(String key, boolean fallback) {
                return preferences.getBoolean(key, fallback);
            }
            @Override public void put(String key, boolean value) {
                preferences.edit().putBoolean(key, value).apply();
            }
        });
        HistoryStore.Store notesStore = new HistoryStore.Store() {
            @Override public String get(String key) { return preferences.getString(key, null); }
            @Override public void update(Map<String, String> values, List<String> removals) {
                notebookChatHistoryLoaded = false;
                notebookChatHistory = null;
                SharedPreferences.Editor edit = preferences.edit();
                for (Map.Entry<String, String> value : values.entrySet()) {
                    edit.putString(value.getKey(), value.getValue());
                }
                for (String key : removals) edit.remove(key);
                edit.apply();
            }
        };
        historyStore = new HistoryStore(notesStore);
        TURN_MEMORY_IO.execute(this::openTurnMemory);
        notebookStore = new NotebookStore(notesStore);
        notebookChats = new NotebookChats(notesStore);
        notebookMemory = new NotebookMemory(notesStore);
        notebookCorrections = new NotebookCorrections(notesStore);
        legacyMigrationComplete = NotebookMigration.migrate(notesStore, notebookStore,
                System.currentTimeMillis());
        suppressedIssueId = preferences.getString(HistoryStore.SUPPRESSED, "");
        restoreLatestIds();
        if (!SEND_LANE.busy() && preferences.getBoolean(PREF_UNRESOLVED_ASK, false)
                && retainedUncertainAsk != null && ASK_MARKER_OWNER.owns(retainedUncertainOwner)) {
            pendingAsk = retainedUncertainAsk;
            pendingAskToken = retainedUncertainToken;
            askRecovery.markUncertain(pendingAsk.attempt);
        } else if (!SEND_LANE.busy()) {
            boolean marker = preferences.getBoolean(PREF_UNRESOLVED_ASK, false);
            if (marker) {
                restoreSavedAttempt(preferences);
            } else {
                askRecovery.syncUnknownMarker(false);
            }
        }
        screen = findViewById(R.id.screen);
        typography = new Typography(this);
        typography.useReader(uiSettings);
        readerTextStyle = new ReaderTextStyle(typography);
        readerTextStyle.watch(getWindow().getDecorView());
        typography.useChoice(uiSettings.typography());
        palette = uiSettings.palette(systemDark());
        resultsScroll = findViewById(R.id.results_scroll);
        prompt = findViewById(R.id.prompt);
        send = findViewById(R.id.ask);
        stop = findViewById(R.id.stop);
        retry = findViewById(R.id.retry);
        reconnect = findViewById(R.id.reconnect);
        resetAsk = findViewById(R.id.reset_ask);
        resetAskCopy = findViewById(R.id.reset_ask_copy);
        info = findViewById(R.id.info);
        settings = findViewById(R.id.settings);
        allow = findViewById(R.id.allow_pc);
        deny = findViewById(R.id.deny_pc);
        reopen = findViewById(R.id.reopen_pc);
        // Pairing actions carry an app-control proof; ignore taps through another app's overlay.
        allow.setFilterTouchesWhenObscured(true);
        deny.setFilterTouchesWhenObscured(true);
        reopen.setFilterTouchesWhenObscured(true);
        pairing = findViewById(R.id.pairing);
        pairingClosed = findViewById(R.id.pairing_closed);
        status = findViewById(R.id.connection);
        error = findViewById(R.id.error);
        composerNotice = findViewById(R.id.composer_notice);
        keepColor(composerNotice);
        question = findViewById(R.id.question);
        pairingText = findViewById(R.id.pairing_text);
        pairingCode = findViewById(R.id.pairing_code);
        pairingCountdown = findViewById(R.id.pairing_countdown);
        if (pairingCountdown != null) pairingCountdown.setTag(R.id.reader_metric, Boolean.TRUE);
        phoneState = findViewById(R.id.phone_state);
        phoneAnswer = findViewById(R.id.phone_answer);
        gpuHeading = findViewById(R.id.gpu_heading);
        gpuState = findViewById(R.id.gpu_state);
        gpuAnswer = findViewById(R.id.gpu_answer);
        RetainedPage carried = getLastNonConfigurationInstance() instanceof RetainedPage page
                ? page : null;
        if (carried != null) foldingState = carried.folding();
        hasHingeSensor = Build.VERSION.SDK_INT >= 30 && getPackageManager().hasSystemFeature(
                android.content.pm.PackageManager.FEATURE_SENSOR_HINGE_ANGLE);
        PostureContinuity continuity = carried == null ? null : carried.continuity();
        if (continuity != null) {
            readingLane = continuity.selectedLane;
            coverExcerptPane = continuity.selectedLane;
        }
        if (state != null) {
            prompt.setText(state.getString("prompt", ""));
            draftRevision = state.getLong("draft_revision", 0);
            draftSendToken = state.getLong("draft_send_token", 0);
            sendState.restore(state.getString("not_sent"), state.getBoolean("send_unconfirmed")
                    ? SendState.Notice.UNCONFIRMED : SendState.Notice.NOT_SENT);
            if (state.getBoolean("send_notice_announced")) sendState.takeUnconfirmedAnnouncement();
        }
        if (continuity != null) {
            prompt.setText(continuity.composerDraft);
            prompt.setSelection(prompt.length());
        }
        prompt.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) {
                draftRevision++;
            }
            // One draft: a change made to the card field while the editor is open (a Send
            // acknowledged, a failed question handed back) shows in the editor at once.
            @Override public void afterTextChanged(Editable text) {
                clearCompactValidationError();
                syncPromptToFocusEditor();
                int notice = draftSendNotice();
                if (sendState.draftChanged(text.toString())) {
                    if (notice == R.string.compose_not_sent
                            && getString(notice).contentEquals(error.getText())) {
                        error.setText("");
                        applyErrorView();
                    }
                    renderComposerNotice();
                }
            }
        });
        makePromptOpenFocus();

        Configuration config = getResources().getConfiguration();
        DeviceProfile profile = currentDeviceProfile(config);
        panel = profile.kind;
        contentWidthDp = profile.widthDp;
        applyWindowSplit(profile.window.split());
        formFactor = FormFactorLayoutPolicy.resolve(profile, config.screenHeightDp);
        layoutMode = FormFactorLayoutPolicy.pageMode(profile);
        coverMode = CoverScreenPolicy.cover(layoutMode);
        frontPageEnabled = true;
        reduceMotionEnabled = readReducedMotion();
        setupNewspaper();
        applySmoothGrowth();
        applyScreenSize();
        applyInsets();
        applyUi();
        send.setOnClickListener(view -> askModels(true));
        stop.setOnClickListener(view -> stopAnswers());
        retry.setOnClickListener(view -> retryFailed());
        phoneConnection.bindReconnectButton(reconnect, pairingFailure::clear);
        resetAsk.setOnClickListener(view -> resetAskTracking());
        info.setOnClickListener(view -> showInfo());
        settings.setOnClickListener(view -> showSettings());
        allow.setOnClickListener(view -> pairingAction("allow"));
        deny.setOnClickListener(view -> pairingAction("deny"));
        reopen.setOnClickListener(view -> sendAction(action("reopen"), null, 0, false));
        prompt.setOnEditorActionListener((view, actionId, event) -> {
            boolean sendAction = actionId == EditorInfo.IME_ACTION_SEND;
            boolean enter = event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                    && !event.isShiftPressed();
            if (!sendAction && !enter) return false;
            if (event == null || event.getAction() == KeyEvent.ACTION_DOWN) askModels();
            return true;
        });
        if (state != null && state.containsKey("expanded_pane")) {
            int sourceOffset = state.getInt("expanded_source_offset", -1);
            ExpandedReaderPosition.Anchor anchor = sourceOffset < 0 ? null
                    : new ExpandedReaderPosition.Anchor(sourceOffset, state.getInt("expanded_viewport_offset"));
            pendingExpandedReader = new ExpandedReaderPosition(state.getString("expanded_pane"),
                    state.getString("expanded_answer_id"), anchor,
                    state.getBoolean("expanded_user_scrolled"), state.getBoolean("expanded_following"),
                    state.getBoolean("expanded_bus_inspector"));
        }
        if (carried != null && carried.snapshot() != null) {
            foldRestored = true;
            cableConnected = designCable != null ? designCable : LinkWatcherService.cableConnected(this);
            reachable = true;
            JSONObject data = carried.snapshot();
            continuity.restoreLanes((pane, laneState, text) -> {
                JSONObject answer = answerOf(data, pane);
                if (answer == null) return;
                try {
                    answer.put("state", laneState);
                    answer.put("text", text);
                } catch (JSONException invalid) {
                    throw new IllegalStateException(invalid);
                }
            });
            setOffline(carried.offline());
            showSnapshot(data, continuity);
            reachable = false;
            setMainStatus(getString(R.string.checking_connection));
            renderLinkBanner(false, hasVisiblePcWork());
            updateButtons();
            restoreAfterLayout(continuity.scrollAnchor);
        } else {
            showWaiting();
        }
        RetainedNotes carriedNotes = carried == null ? null : carried.notes();
        if (carriedNotes == null || carriedNotes.pendingDelete() == null) restorePendingNoteDelete();
        if (carriedNotes != null) restoreNotes(carriedNotes);
        else if (state != null && state.containsKey("note_draft_title")) {
            String body = state.getString("note_draft_body", "");
            RewritePreview.Saved saved = RewritePreview.Saved.restore(state.getString("rewrite_preview"),
                    state.getString("rewrite_preview_mode"), state.getString("rewrite_preview_shape"));
            RewriteDraft preview = saved == null ? null
                    : new RewriteDraft(body, saved.result(), saved.mode(), saved.shape(), true, null);
            restoreNotes(new RetainedNotes(state.getString("note_draft_notebook", ""),
                    state.getString("note_draft_id", ""), true,
                    state.getString("note_draft_title", ""), body,
                    state.getInt("note_draft_title_start", -1), state.getInt("note_draft_title_end", -1),
                    state.getInt("note_draft_body_start", -1), state.getInt("note_draft_body_end", -1),
                    state.getBoolean("note_draft_title_focused"), false, preview, null, 0, null));
        }
        if (carriedNotes == null && state != null && state.getBoolean("note_draft_too_large")) {
            showAlert(new AlertDialog.Builder(this).setMessage(R.string.notes_draft_too_large)
                    .setPositiveButton(android.R.string.ok, null));
        }
        if (state != null) {
            String scrollNotebook = state.getString("notebook_scroll_id");
            if (scrollNotebook != null) {
                if (notesPageRoot == null) {
                    activeNotebookId = scrollNotebook;
                    activeNoteId = "";
                    openNotesPage();
                }
                if (scrollNotebook.equals(activeNotebookId)) {
                    pendingNotebookScrollY = state.getInt("notebook_scroll_y", -1);
                    if (state.containsKey("notebook_jump_id")) {
                        NotebookTimeline.Kind kind = notebookTab == NotebookTabs.Tab.CHATS
                                ? NotebookTimeline.Kind.CHAT : NotebookTimeline.Kind.NOTE;
                        pendingRailJump = new NotebookTimeline.Item(
                                kind, state.getString("notebook_jump_id"), 0);
                    }
                }
            }
            NotebookTabs.MemoryDraft draft = NotebookTabs.MemoryDraft.restore(
                    state.getString("notebook_memory_editor_id"),
                    state.getString("notebook_memory_draft"));
            if (draft != null) {
                if (notebookTabRow == null) {
                    activeNotebookId = draft.notebookId();
                    activeNoteId = "";
                    openNotesPage();
                }
                editNotebookMemory(draft);
            }
            NotebookCorrectionUi.Draft correction = NotebookCorrectionUi.Draft.restore(
                    state.getString("notebook_correction_id"),
                    state.getString("notebook_correction_wrong"),
                    state.getString("notebook_correction_right"));
            if (correction != null && notebookStore.hasNotebookId(correction.notebookId())) {
                notebookTab = NotebookTabs.Tab.MEMORY;
                if (!correction.notebookId().equals(activeNotebookId)) {
                    activeNotebookId = correction.notebookId();
                    activeNoteId = "";
                }
                if (notebookTabRow == null) openNotesPage();
                else renderNotebookList();
                correctNotebookMemory(correction);
            }
        }
        syncNotesToTurnMemory();
        foldingWindow.observe(this, observation -> {
            if (observation.equals(foldingState)) return;
            foldingState = observation;
            updateWindowLayout(getResources().getConfiguration());
        });
        boolean hasAnswerHistory = !latestRequestIds.isEmpty() || !latestRequestedPanes.isEmpty()
                || !preferences.getString("latest_question", "").isEmpty();
        if (state == null && hasAnswerHistory && !preferences.getBoolean("welcome_seen", false)) {
            preferences.edit().putBoolean("welcome_seen", true).apply();
        }
        if (WelcomePolicy.shouldShow(state == null, preferences.getBoolean("welcome_seen", false),
                hasAnswerHistory)) {
            screen.post(() -> {
                if (!isFinishing() && !isDestroyed() && !pairingShowing()) showWelcome();
            });
        }
        if (state != null && state.getBoolean("compose_focus", false)) {
            // Rebuilt for a new screen (fold, cover) with the editor open: reopen it, no motion.
            screen.post(() -> {
                String anchorId = state.getString("follow_up_anchor", "");
                FollowUpPreparation.Request pending = FOLLOW_UP_PREPARATION.pending();
                followUpAnchor = state.getBoolean("follow_up_preparing") && pending != null
                        && anchorId.equals(pending.draft().anchorId())
                        ? pending.anchor() : historyStore.read(anchorId);
                followUpPane = state.getString("follow_up_pane", "");
                followUpNotebookId = state.getString("follow_up_notebook", "");
                followUpSource = FollowUpContext.Source.values()[state.getInt("follow_up_source", 0)];
                openComposeFocus(false);
                if (focusEditor == null || !composeFocus.editing()) return;
                int length = focusEditor.length();
                int start = state.getInt("compose_selection_start", length);
                int end = state.getInt("compose_selection_end", length);
                focusEditor.setSelection(Math.max(0, Math.min(start, length)),
                        Math.max(0, Math.min(end, length)));
                if (state.getBoolean("follow_up_preparing") && pending == null) {
                    showFocusSendError(getString(R.string.compose_not_sent));
                }
                deliverFollowUpPack();
            });
        }
        phoneConnection.launch();
    }

    private void applyInsets() {
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            screen.setOnApplyWindowInsetsListener((view, windowInsets) -> {
                Insets bars = windowInsets.getInsets(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                Insets keyboard = windowInsets.getInsets(WindowInsets.Type.ime());
                Insets gestures = windowInsets.getInsets(WindowInsets.Type.systemGestures());
                insetLeft = bars.left;
                insetTop = bars.top;
                insetRight = bars.right;
                int previousInsetBottom = insetBottom;
                insetBottom = NotesSheet.dockInset(bars.bottom, gestures.bottom, keyboard.bottom);
                boolean imeVisible = windowInsets.isVisible(WindowInsets.Type.ime());
                pageImeVisible = imeVisible;
                applyDockVisibility();
                applyScreenBottomReserve();
                if (landscapeLayout && notesSheetState != NotesSheet.State.COLLAPSED
                        && insetBottom != previousInsetBottom) {
                    setNotesSheetState(notesSheetState, false);
                }
                // The focused editor floats above the page; the page keeps its resting layout.
                if (compactLayout) setCompactKeyboardMode(imeVisible && !composeFocus.visible());
                return windowInsets;
            });
            screen.requestApplyInsets();
        } else {
            screen.setFitsSystemWindows(true);
        }
    }

    private void applyScreenSize() {
        landscapeLayout = layoutMode == CoverScreenPolicy.Mode.WIDE;
        compactLayout = layoutMode == CoverScreenPolicy.Mode.COMPACT || coverMode;
        typography.useCover(coverMode);
        typography.defaults(screen);
        if (frontPageEnabled && (frontMasthead != null || foldStatus != null)) {
            refreshFrontPageMasthead();
            if (frontDateline != null) frontDateline.setVisibility(coverMode ? View.GONE : View.VISIBLE);
            header.setMinimumHeight(dp(OneLineMastheadPolicy.heightDp(
                    getResources().getConfiguration().fontScale)));
        }
        // Buttons built before coverMode was set still have inner-screen padding and min height.
        for (Button laneRetry : laneRetryButtons.values()) applyLaneRetryMetrics(laneRetry);
        applyComposerRowHeight(false);
        applyDeviceBandMode();
        if (landscapeLayout && !frontPageEnabled) {
            detach(heatMeter);
            header.addView(heatMeter, header.indexOfChild(info), new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            arrangeLandscapeTopRow();
            lastCollapseFraction = -1f;
            setHeaderCollapse(0);
        }
        if (compactLayout) {
            if (!frontPageEnabled) {
                LinearLayout root = (LinearLayout) screen;
                ((ViewGroup) status.getParent()).removeView(status);
                status.setPadding(dp(12), dp(Space.XS), dp(12), dp(Space.XS));
                typography.state(status);
                status.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
                status.setSingleLine(false);
                status.setMaxLines(2);
                status.setEllipsize(TextUtils.TruncateAt.END);
                status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
                int afterHeader = root.indexOfChild(header) + 1;
                root.addView(status, afterHeader, new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT));
                if (!coverMode) {
                    compactLaneStatus = stateText("");
                    typography.tabular(compactLaneStatus);
                    compactLaneStatus.setPadding(dp(12), 0, dp(12), dp(Space.XS));
                    compactLaneStatus.setAccessibilityLiveRegion(
                            View.ACCESSIBILITY_LIVE_REGION_POLITE);
                    root.addView(compactLaneStatus, afterHeader + 1,
                            new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                                    LinearLayout.LayoutParams.WRAP_CONTENT));
                }
                updateCompactLaneStatus();
                resultsScroll.addOnLayoutChangeListener((view, left, top, right, bottom,
                        oldLeft, oldTop, oldRight, oldBottom) -> {
                    if (bottom - top != oldBottom - oldTop) {
                        view.removeCallbacks(coverResultsCheck);
                        view.post(coverResultsCheck);
                    }
                });
            }
        }
        if (!frontPageEnabled && NewspaperLayoutDecision.stackedHeader(
                getResources().getConfiguration().fontScale, compactLayout, landscapeLayout)) {
            stackLargeFontHeader();
        }
        configureQuestionHeadline(question);
        applyResultsContentPadding();
        syncErrorVisibility();
        if (coverMode) applyCoverChrome();
        if (frontPageEnabled) setupFrontPageChrome();
        arrangeArticles();
        setupNotesDock();
        if (FormFactorLayoutPolicy.flipLedgerCover(panel) && flipCoverPanel != null) {
            updateFlipCoverLedger(ScoreboardLedger.rows(timingLanes == null
                    ? Collections.emptyList() : timingLanes, true));
        }
    }

    /** On a short inner screen, the input and device band share a row above the answer columns. */
    private void arrangeLandscapeTopRow() {
        if (frontPageEnabled || deviceBand == null) return;
        LinearLayout root = (LinearLayout) screen;
        LinearLayout composer = composerView();
        if (composer == null) return;
        int index = root.indexOfChild(composer);
        if (index < 0) return;
        root.removeView(composer);
        detach(deviceBand);
        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);
        topRow.setPadding(dp(12), 0, dp(12), 0);
        topRow.addView(composer, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams bandParams = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1.6f);
        bandParams.leftMargin = dp(8);
        topRow.addView(deviceBand, bandParams);
        root.addView(topRow, index, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
    }

    private DeviceProfile currentDeviceProfile(Configuration config) {
        WindowSizeClass.Feature feature = foldingState.feature();
        if (feature != null) {
            Rect bounds = FoldingWindow.windowBounds(this);
            if (feature.bounds().windowW != bounds.width() || feature.bounds().windowH != bounds.height()) {
                foldingState = FoldingWindow.UNKNOWN;
                feature = null;
            }
        }
        if (feature == null) {
            SpanGeometry hinge = HingeProbe.probe(this);
            if (hinge != SpanGeometry.NONE) {
                feature = new WindowSizeClass.Feature(WindowSizeClass.Orientation.VERTICAL, true, hinge);
            }
        }
        Display display = Build.VERSION.SDK_INT >= 30 ? getDisplay() : getWindowManager().getDefaultDisplay();
        boolean onSecondaryDisplay = display != null && display.getDisplayId() != Display.DEFAULT_DISPLAY;
        return DeviceProfile.identify(config.screenWidthDp, config.screenHeightDp,
                getResources().getDisplayMetrics().density, config.fontScale, foldingState.posture(),
                feature, hasHingeSensor, onSecondaryDisplay, isInMultiWindowMode());
    }

    private void applyWindowSplit(WindowSizeClass.Split split) {
        windowSplit = split;
        if (split == null) return;
        WindowSizeClass.Pane pane = split.primaryPane();
        View root = findViewById(R.id.root);
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) root.getLayoutParams();
        params.setMargins(pane.leftPx(), pane.topPx(), split.windowWidthPx() - pane.rightPx(),
                split.windowHeightPx() - pane.bottomPx());
        root.setLayoutParams(params);
    }

    private void fitDialogToPane(Window window) {
        if (windowSplit == null) return;
        WindowSizeClass.Pane pane = windowSplit.primaryPane();
        WindowManager.LayoutParams params = window.getAttributes();
        params.width = pane.widthPx();
        if (windowSplit.orientation() == WindowSizeClass.Orientation.HORIZONTAL) {
            params.height = pane.heightPx();
            params.gravity = Gravity.TOP | Gravity.LEFT;
            params.y = pane.topPx();
        } else {
            params.gravity = (params.gravity & Gravity.VERTICAL_GRAVITY_MASK) | Gravity.LEFT;
            if ((params.gravity & Gravity.VERTICAL_GRAVITY_MASK) == 0) {
                params.gravity |= Gravity.CENTER_VERTICAL;
            }
        }
        params.x = pane.leftPx();
        window.setAttributes(params);
    }

    private boolean foldFrontPage() {
        return panel == DeviceProfile.Kind.FOLD8_OUTER || panel == DeviceProfile.Kind.FOLD8_INNER
                || FormFactorLayoutPolicy.flipLedgerInner(panel);
    }

    private boolean foldSplit() {
        return FormFactorLayoutPolicy.foldSplit(panel, formFactor.layout);
    }

    /**
     * The manifest declares configChanges for screen size, so folding does not restart the activity.
     * Only rebuild when the layout family changes (inner page, compact page, cover page).
     * It also declares the hardware keyboard (attached, detached, slid open or shut): that only
     * re-runs the dock's rule, since a hardware keyboard on the ask field hides the dock.
     */
    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        int changes = shownConfig == null ? ~0 : newConfig.diff(shownConfig);
        shownConfig = new Configuration(newConfig);
        if (recreating) return;
        // A hardware keyboard with arrow keys also changes navigation; navigationHidden is
        // reported under CONFIG_KEYBOARD_HIDDEN. All three are declared in configChanges.
        int keyboardBits = ActivityInfo.CONFIG_KEYBOARD | ActivityInfo.CONFIG_KEYBOARD_HIDDEN
                | ActivityInfo.CONFIG_NAVIGATION;
        if (changes != 0 && (changes & ~keyboardBits) == 0) {
            applyDockVisibility();
            return;
        }
        updateWindowLayout(newConfig);
    }

    @Override
    public void onMultiWindowModeChanged(boolean inMultiWindow, Configuration newConfig) {
        super.onMultiWindowModeChanged(inMultiWindow, newConfig);
        if (screen != null) updateWindowLayout(newConfig);
    }

    private void updateWindowLayout(Configuration config) {
        if (recreating) return;
        DeviceProfile profile = currentDeviceProfile(config);
        if (CoverScreenPolicy.needsRecreate(layoutMode, FormFactorLayoutPolicy.pageMode(profile))
                || panel != profile.kind || !Objects.equals(windowSplit, profile.window.split())) {
            retainedPage = captureRetainedPage();
            if (focusMotion != null) focusMotion.cancel();
            recreating = true;
            FOLLOW_UP_PREPARATION.detach(followUpPackListener);
            recreate();
        } else {
            contentWidthDp = profile.widthDp;
            if (foldFrontPage()) refreshFoldLayout();
            arrangeArticles();
            applyUi();
            if (FormFactorLayoutPolicy.flipLedgerCover(panel) && flipCoverBody != null) {
                updateFlipCoverLedger(ScoreboardLedger.rows(timingLanes, true));
            }
            settleComposeFocus();
            applyDockVisibility();
        }
    }

    /** Cover-only chrome: smaller masthead and no dateline. */
    private void applyCoverChrome() {
        if (frontMasthead != null) frontMasthead.updateStyle(palette,
                getResources().getConfiguration().fontScale);
        else {
            typography.display(bigMasthead, CoverScreenPolicy.MASTHEAD_SP);
            if (mastheadBlock.getChildCount() > 1) mastheadBlock.getChildAt(1).setVisibility(View.GONE);
        }
        status.setMinLines(1);
        status.setMaxLines(2);
        status.setEllipsize(TextUtils.TruncateAt.END);
        applyComposerRowHeight(false);
        screen.getViewTreeObserver().addOnGlobalLayoutListener(this::applyCoverSpacePolicy);
    }

    /** Fit cover chrome around the results and reconnect action. */
    private void applyCoverSpacePolicy() {
        if (!coverMode || screen.getHeight() <= 0) return;
        if (coverDockFitDirty && screen.isLayoutRequested()) return;
        LinearLayout root = (LinearLayout) screen;
        View composer = composerView();
        if (composer == null) return;
        View results = findViewById(R.id.results_stage);
        int essential = Math.max(composer.getMinimumHeight(), composer.getMeasuredHeight());
        for (int i = 0; i < root.getChildCount(); i++) {
            View child = root.getChildAt(i);
            if (child == composer || child == results || child == status || child == heatMeter
                    || child.getVisibility() == View.GONE) continue;
            essential += Math.max(child.getHeight(), child.getMeasuredHeight());
        }
        int available = screen.getHeight() - insetTop - insetBottom;
        int oneLineStatus = coverTextHeight(status, 1);
        int statusExtra = Math.max(0, coverTextHeight(status, 2) - oneLineStatus);
        int heatHeight = frontPageEnabled ? 0
                : HeatMeter.known(heatStatus) ? coverTextHeight(heatMeter, 1) : 0;
        essential += oneLineStatus;
        boolean retryVisible = false;
        int retryHeight = dp(CoverScreenPolicy.COVER_RETRY_MIN_DP);
        for (String pane : mountedPanes) {
            Button retry = laneRetryButtons.get(pane);
            if (retry != null && retry.getVisibility() == View.VISIBLE) {
                if (coverDockFitDirty && retry.isShown() && retry.isLayoutRequested()) return;
                retryVisible = true;
                retryHeight = Math.max(retryHeight, retry.getHeight());
                break;
            }
        }
        int laneMin = dp(CoverScreenPolicy.resultsMinDp(retryVisible));
        if (retryVisible) laneMin += Math.max(0, retryHeight - dp(CoverScreenPolicy.COVER_RETRY_MIN_DP));
        int mastheadHeight = mastheadBlock.getMeasuredHeight();
        // Use the natural height to make the decision stable after the masthead collapses.
        if (mastheadBlock.getVisibility() != View.GONE && !coverCompactMasthead
                && lastCollapseFraction == 0f) {
            expandedMastheadHeightPx = Math.max(expandedMastheadHeightPx, mastheadHeight);
        }
        int withoutMasthead = essential;
        if (mastheadBlock.getVisibility() != View.GONE) {
            withoutMasthead -= Math.max(mastheadBlock.getHeight(), mastheadHeight);
        }
        int fullChrome = withoutMasthead + expandedMastheadHeightPx;
        int bandPx = deviceBand != null && deviceBand.getVisibility() == View.VISIBLE
                && deviceBand.getParent() == resultsContent
                ? Math.max(deviceBand.getHeight(), deviceBand.getMeasuredHeight()) : 0;
        boolean compactMasthead = !compactImeVisible
                && CoverScreenPolicy.compactMastheadForLane(available, fullChrome,
                        CoverScreenPolicy.laneMinWithDeviceBand(laneMin, bandPx));
        if (coverCompactMasthead != compactMasthead) {
            coverCompactMasthead = compactMasthead;
            lastCollapseFraction = -1f;
            coverDockFitDirty = true;
            setHeaderCollapse(resultsScroll.getScrollY());
            screen.requestLayout();
            return;
        }
        coverDockFitDirty = false;
        int chromeAvailable = retryVisible ? available - collapsedDockReserve()
                : screen.getHeight() - screen.getPaddingTop() - screen.getPaddingBottom();
        CoverScreenPolicy.Chrome chrome = CoverScreenPolicy.chromeForSpace(
                chromeAvailable, essential + (retryVisible ? laneMin : 0), statusExtra, heatHeight);
        status.setVisibility(View.VISIBLE);
        if (status.getMaxLines() != chrome.statusLines) status.setMaxLines(chrome.statusLines);
        heatMeter.setVisibility(!frontPageEnabled && chrome.heat ? View.VISIBLE : View.GONE);
        if (pendingCoverRetryReveal != null) resultsScroll.post(this::revealCoverRetry);
    }

    private void revealCoverRetry() {
        Button retry = pendingCoverRetryReveal;
        if (retry == null || screen.isLayoutRequested() || resultsScroll.getHeight() <= 0
                || resultsScroll.isLayoutRequested() || retry.isLayoutRequested()
                || retry.getHeight() <= 0) return;
        if (resultsScroll.getScrollY() != pendingCoverRetryScrollY) {
            pendingCoverRetryReveal = null;
            return;
        }
        if (!retry.isShown() || coverCancelledAnswerId.isEmpty()) {
            pendingCoverRetryReveal = null;
            return;
        }
        if (findDockAccessibilityFocus(bottomDock) != null) {
            pendingCoverRetryReveal = null;
            return;
        }
        for (String pane : mountedPanes) {
            if (retry != laneRetryButtons.get(pane)) continue;
            PaneViews article = paneViews.get(pane);
            int stateTop = yInScrollContent(article.state);
            int retryTop = yInScrollContent(retry);
            int retryBottom = retryTop + retry.getHeight();
            int previewBottom = retryBottom;
            if (article.answer.getVisibility() == View.VISIBLE && article.answer.getLineCount() > 0) {
                previewBottom = Math.max(previewBottom, yInScrollContent(article.answer)
                        + article.answer.getTotalPaddingTop() + article.answer.getLineHeight());
            }
            int viewportHeight = resultsScroll.getHeight();
            if (bottomDock != null && bottomDock.isShown()) {
                // Closing the sheet schedules a new layout. Keep the reveal through the animation.
                if (notesSheetState != NotesSheet.State.COLLAPSED
                        || currentNotesSheetHeight() > notesCollapsedH()) return;
                if (!bottomDock.isLaidOut() || bottomDock.isLayoutRequested()) return;
                int[] location = new int[2];
                resultsScroll.getLocationInWindow(location);
                int resultsTop = location[1];
                bottomDock.getLocationInWindow(location);
                viewportHeight = CoverScreenPolicy.retryRevealViewportHeight(
                        viewportHeight, location[1] - resultsTop);
            }
            if (viewportHeight < retry.getHeight()) return;
            int oldScrollTop = resultsScroll.getScrollY();
            resultsScroll.scrollTo(0, CoverScreenPolicy.retryScrollTop(
                    yInScrollContent(article.card), stateTop, retryBottom, previewBottom, viewportHeight));
            int scrollTop = resultsScroll.getScrollY();
            pendingCoverRetryScrollY = scrollTop;
            if (!CoverScreenPolicy.keepRetryRevealPending(
                    scrollTop <= retryTop && retryBottom <= scrollTop + viewportHeight,
                    scrollTop != oldScrollTop, false)) {
                pendingCoverRetryReveal = null;
            }
            return;
        }
        pendingCoverRetryReveal = null;
    }

    private int coverTextHeight(TextView view, int maxLines) {
        CharSequence text = view.getText();
        if (TextUtils.isEmpty(text)) {
            return view.getLineHeight() + view.getPaddingTop() + view.getPaddingBottom();
        }
        int width = view.getWidth() > 0 ? view.getWidth()
                : screen.getWidth() - screen.getPaddingLeft() - screen.getPaddingRight();
        int textWidth = Math.max(1, width - view.getPaddingLeft() - view.getPaddingRight());
        StaticLayout lines = StaticLayout.Builder.obtain(text, 0, text.length(),
                view.getPaint(), textWidth)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setIncludePad(view.getIncludeFontPadding())
                .setLineSpacing(view.getLineSpacingExtra(), view.getLineSpacingMultiplier())
                .setMaxLines(maxLines)
                .build();
        return lines.getHeight() + view.getPaddingTop() + view.getPaddingBottom();
    }

    private void reserveCoverActionRow(int rowHeight) {
        if (!coverMode) return;
        LinearLayout composer = composerView();
        LinearLayout row = findViewById(R.id.input_row);
        if (composer == null || row == null) return;
        int rowMinimum = Math.max(rowHeight, dp(CoverScreenPolicy.MIN_ACTION_ROW_DP))
                + row.getPaddingTop() + row.getPaddingBottom();
        row.setMinimumHeight(rowMinimum);
        composer.setMinimumHeight(rowMinimum
                + composer.getPaddingTop() + composer.getPaddingBottom());
    }

    private void applyComposerRowHeight(boolean keyboardVisible) {
        int rowHeight = dp(coverMode ? CoverScreenPolicy.composerRowDp(keyboardVisible)
                : CoverLayoutPolicy.composerRowHeightDp(
                        compactLayout, keyboardVisible, landscapeLayout));
        boolean largeFontInner = NewspaperLayoutDecision.stackedHeader(
                getResources().getConfiguration().fontScale, compactLayout, landscapeLayout);
        LinearLayout composer = composerView();
        LinearLayout row = findViewById(R.id.input_row);
        if (composer != null) {
            composer.setBackground(dockBackground());
            composer.setClipChildren(false);
            composer.setClipToPadding(false);
            int vertical = dp(Space.S);
            composer.setPadding(dp(12), vertical, dp(12), vertical);
        }
        if (row != null) {
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setClipChildren(false);
            row.setClipToPadding(false);
            row.setPadding(dp(1), dp(1), dp(1), dp(1));
            row.setBackgroundColor(dockColor());
        }
        LinearLayout.LayoutParams promptParams = prompt.getLayoutParams() instanceof LinearLayout.LayoutParams
                ? (LinearLayout.LayoutParams) prompt.getLayoutParams()
                : new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1);
        promptParams.width = 0;
        boolean allowTallerRow = largeFontInner || typography.readerEnabled();
        promptParams.height = allowTallerRow ? LinearLayout.LayoutParams.WRAP_CONTENT : rowHeight;
        promptParams.weight = 1;
        promptParams.topMargin = 0;
        promptParams.bottomMargin = 0;
        promptParams.leftMargin = 0;
        promptParams.rightMargin = 0;
        prompt.setPadding(dp(12), dp(Space.M), dp(12), dp(Space.M));
        prompt.setIncludeFontPadding(true);
        Paint.FontMetricsInt font = prompt.getPaint().getFontMetricsInt();
        prompt.setMinHeight(allowTallerRow
                ? NewspaperLayoutDecision.composerMinHeightPx(rowHeight, font.top, font.bottom,
                        prompt.getPaddingTop(), prompt.getPaddingBottom())
                : rowHeight);
        prompt.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        prompt.setBackground(panelDrawable(palette.stroke()));
        prompt.setHintTextColor(themeColor(R.color.you_asked_label));
        prompt.setTextColor(themeColor(R.color.newspaper_ink));
        prompt.setLayoutParams(promptParams);
        for (Button button : new Button[]{send, stop, reconnect, resetAsk}) {
            LinearLayout.LayoutParams action = button.getLayoutParams() instanceof LinearLayout.LayoutParams
                    ? (LinearLayout.LayoutParams) button.getLayoutParams()
                    : new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, rowHeight);
            action.width = LinearLayout.LayoutParams.WRAP_CONTENT;
            action.height = typography.readerEnabled() ? LinearLayout.LayoutParams.WRAP_CONTENT : rowHeight;
            action.leftMargin = dp(Space.S);
            action.topMargin = 0;
            action.bottomMargin = 0;
            action.gravity = Gravity.CENTER_VERTICAL;
            button.setMinHeight(rowHeight);
            button.setMinimumHeight(rowHeight);
            button.setMinWidth(dp(FlipLedgerPageBuilder.COVER_ACTION_WIDTH_DP));
            button.setMinimumWidth(dp(FlipLedgerPageBuilder.COVER_ACTION_WIDTH_DP));
            button.setPaddingRelative(dp(8), 0, dp(8), 0);
            zeroButtonInsets(button);
            button.setIncludeFontPadding(false);
            button.setGravity(Gravity.CENTER);
            button.setLayoutParams(action);
        }
        if (FormFactorLayoutPolicy.flipLedgerCover(panel)) {
            FlipLedgerPageBuilder.coverActions(send, stop, resetAsk,
                    dp(FlipLedgerPageBuilder.COVER_ACTION_WIDTH_DP),
                    rowHeight, dp(CoverScreenPolicy.MIN_ACTION_ROW_DP));
        }
        reserveCoverActionRow(rowHeight);
    }

    /** Framework Button insets default to a few dp and sit the label high; zero them on API 29+. */
    private static void zeroButtonInsets(Button button) {
        try {
            button.getClass().getMethod("setInsetTop", int.class).invoke(button, 0);
            button.getClass().getMethod("setInsetBottom", int.class).invoke(button, 0);
        } catch (ReflectiveOperationException ignored) {
            // Older stubs have no inset setters; padding already has no vertical inset.
        }
    }

    private Map<String, String> coverStates() {
        Map<String, String> states = new HashMap<>();
        for (String pane : paneOrder) {
            PaneViews article = paneViews.get(pane);
            if (article != null) states.put(pane,
                    CoverScreenPolicy.visibleState(article.state.getText().toString()));
        }
        return states;
    }

    private boolean coverUserBusy() {
        if (articleDialog != null && articleDialog.isShowing()) return true;
        boolean touching = false;
        for (PaneViews article : paneViews.values()) touching |= article.touching;
        long now = SystemClock.uptimeMillis();
        if (touching) coverInteractionMs = now;
        return CoverScreenPolicy.userBusy(touching, false, now, coverInteractionMs);
    }

    /** Re-ranks the visible panes (never under a reader's finger) and refreshes LIVE/PAUSED chips. */
    private void refreshCover() {
        if (!coverMode || frontPageEnabled || paneOrder.isEmpty() || answers == null) return;
        Map<String, String> states = coverStates();
        List<String> wanted = CoverScreenPolicy.visiblePanes(
                paneOrder, states, coverShown, CoverScreenPolicy.MAX_PANES);
        if (CoverScreenPolicy.shouldRearrange(coverShown, wanted, coverUserBusy())) {
            arrangeArticles();
        }
        for (String pane : paneOrder) {
            PaneViews article = paneViews.get(pane);
            if (article == null) continue;
            String state = states.get(pane);
            PausedChip.applyCoverKicker(article.kicker, CoverScreenPolicy.kicker(pane, state),
                    palette, dp(Space.S), dp(Space.XS));
        }
        updateCoverMore();
    }

    private void updateCoverMore() {
        if (coverMore == null) return;
        String label = CoverScreenPolicy.moreLabel(
                CoverScreenPolicy.hiddenCount(paneOrder.size(), coverShown.size()));
        setIfChanged(coverMore, label);
        coverMore.setVisibility(label.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void arrangeCoverArticles() {
        coverShown = CoverScreenPolicy.visiblePanes(
                paneOrder, coverStates(), coverShown, CoverScreenPolicy.MAX_PANES);
        mountedPanes.clear();
        mountedPanes.addAll(coverShown);
        for (int i = 0; i < coverShown.size(); i++) {
            PaneViews pane = paneViews.get(coverShown.get(i));
            if (pane == null) continue;
            typography.body(pane.answer, LaneCardLayout.bodySp(true, true));
            putWrapCard(answers, pane.card, LaneCardLayout.MIN_LANE_DP,
                    LaneCardLayout.gapDp(i));
        }
        if (coverMore == null) {
            coverMore = bylineText("");
            coverMore.setPadding(dp(4), dp(8), dp(4), dp(4));
        }
        detach(coverMore);
        answers.addView(coverMore, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        updateCoverMore();
    }

    private void setCompactKeyboardMode(boolean keyboardVisible) {
        if (compactImeVisible == keyboardVisible) return;
        compactImeVisible = keyboardVisible;
        prompt.setMaxLines(keyboardVisible ? 1 : 3);
        if (!keyboardVisible) header.setVisibility(View.VISIBLE);
        int mastheadDp = coverMode ? CoverScreenPolicy.mastheadDp(keyboardVisible)
                : CoverLayoutPolicy.mastheadHeightDp(compactLayout, keyboardVisible);
        mastheadBlock.setVisibility(mastheadDp == 0 ? View.GONE : View.VISIBLE);
        applyComposerRowHeight(keyboardVisible);
        LinearLayout composer = composerView();
        if (composer != null) composer.setPadding(dp(12),
                keyboardVisible ? 0 : dp(Space.XS), dp(12),
                keyboardVisible ? 0 : dp(coverMode ? Space.XS : Space.S));
        if (coverMode) reserveCoverActionRow(dp(CoverScreenPolicy.composerRowDp(keyboardVisible)));
        lastCollapseFraction = -1f;
        setHeaderCollapse(resultsScroll.getScrollY());
        applyComposerState();
        if (keyboardVisible) screen.post(coverResultsCheck);
    }

    private void ensureCoverResultsArea() {
        if (!compactLayout) return;
        boolean titleShown = header.getVisibility() == View.VISIBLE;
        int resultsDp = (int) (resultsScroll.getHeight()
                / getResources().getDisplayMetrics().density);
        switch (CoverLayoutPolicy.resultsStep(compactImeVisible, resultsDp, titleShown)) {
            case TOGGLE_TITLE:
                header.setVisibility(titleShown ? View.GONE : View.VISIBLE);
                break;
            case REVEAL:
                revealVisible(false);
                break;
            default:
                break;
        }
    }

    private void applyComposerState() {
        ComposerViews views = ComposerViews.of(composerView(), prompt,
                findViewById(R.id.question_label));
        LinearLayout composer = composerView();
        View questionLabel = findViewById(R.id.question_label);
        if (views.showComposer && composer != null) composer.setVisibility(View.VISIBLE);
        if (views.showPrompt && prompt != null) prompt.setVisibility(View.VISIBLE);
        if (views.hideQuestionLabel && questionLabel != null) {
            questionLabel.setVisibility(FormFactorLayoutPolicy.flipLedgerCover(panel)
                    && flipCoverBudget != null && flipCoverBudget.askLabel()
                    ? View.VISIBLE : View.GONE);
        }
    }

    private LinearLayout composerView() {
        View composer = findViewById(R.id.composer);
        if (composer == null) composer = findViewById(R.id.front_composer);
        return composer instanceof LinearLayout ? (LinearLayout) composer : null;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void applySmoothGrowth() {
        enableSmoothGrowth(answers);
        for (PaneViews pane : paneViews.values()) enableSmoothGrowth(pane.card);
        if (notesCard != null) enableSmoothGrowth(notesCard);
    }

    private void enableSmoothGrowth(ViewGroup group) {
        if (group == null) return;
        if (reduceMotionEnabled) {
            group.setLayoutTransition(null);
            return;
        }
        LayoutTransition transition = new LayoutTransition();
        transition.enableTransitionType(LayoutTransition.CHANGING);
        transition.setAnimateParentHierarchy(false);
        // One calm tempo for every change: no 300 ms platform default, no staggered start
        // delays (a paused chip or Retry row appears with its card, not after it).
        transition.setDuration(MotionPolicy.durationMs(MotionPolicy.Kind.STATE, false));
        transition.setDuration(LayoutTransition.CHANGING, LaneCardLayout.GROW_MS);
        DecelerateInterpolator decelerate = new DecelerateInterpolator();
        for (int type : new int[]{LayoutTransition.APPEARING, LayoutTransition.DISAPPEARING,
                LayoutTransition.CHANGE_APPEARING, LayoutTransition.CHANGE_DISAPPEARING,
                LayoutTransition.CHANGING}) {
            transition.setStartDelay(type, 0);
            transition.setInterpolator(type, decelerate);
        }
        transition.setStagger(LayoutTransition.CHANGE_APPEARING, 0);
        transition.setStagger(LayoutTransition.CHANGE_DISAPPEARING, 0);
        transition.setStagger(LayoutTransition.CHANGING, 0);
        group.setLayoutTransition(transition);
    }

    private static final class PaneViews {
        final String pane;
        final LinearLayout card;
        final TextView kicker, heading, byline, state, speed, answer;
        final ScrollView bodyScroll;
        final NewspaperLayoutDecision.FollowTail follow =
                new NewspaperLayoutDecision.FollowTail();
        String modelLabel = "";
        String renderedAnswerId = "";
        String rawAnswer = "";
        int words;
        float downX, downY;
        boolean touching;
        float lastTouchY;
        boolean userScrolled, programmaticScroll;
        String lastRenderedState = "";
        boolean repeatsParentAnswer;
        String archivedState;
        /** Live line replacing the plain state while the lane streams or thinks. */
        TextView recoveryPrompt;
        LinearLayout titleRow;
        TextView working;
        TextView workingCount;
        LinearLayout workingRow;
        final WorkingSpans workingSpans = new WorkingSpans();

        PaneViews(String pane, LinearLayout card, TextView kicker, TextView heading,
                  TextView byline,
                  TextView state, TextView speed, TextView answer, ScrollView bodyScroll) {
            this.pane = pane;
            this.card = card;
            this.kicker = kicker;
            this.heading = heading;
            this.byline = byline;
            this.state = state;
            this.archivedState = state.getText().toString();
            this.speed = speed;
            this.answer = answer;
            this.bodyScroll = bodyScroll;
        }
    }

    private TextView newspaperText(String text) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextColor(themeColor(R.color.newspaper_ink));
        return view;
    }

    private TextView headingText(String text) {
        TextView view = newspaperText(text);
        typography.headline(view, typography.headingSp());
        return view;
    }

    private TextView labelText(String text) {
        TextView view = newspaperText(text);
        typography.kicker(view);
        return view;
    }

    private TextView stateText(String text) {
        TextView view = newspaperText(text);
        typography.state(view);
        return view;
    }

    private static void copyByline(TextView destination, TextView source) {
        CharSequence before = destination.getText();
        CharSequence after = source.getText();
        if (!TextUtils.equals(before, after) || (before instanceof Spanned) != (after instanceof Spanned)) {
            destination.setText(after);
        }
    }

    private TextView bylineText(String text) {
        TextView view = newspaperText(text);
        typography.byline(view);
        return view;
    }

    private TextView bodyText(String text) {
        TextView view = newspaperText(text);
        typography.body(view, typography.bodySp());
        return view;
    }

    private TextView displayText(String text, int sizeSp) {
        TextView view = newspaperText(text);
        typography.display(view, sizeSp);
        return view;
    }

    private TextView elapsedText(String text) {
        TextView view = newspaperText(text);
        typography.headline(view, ELAPSED_DISPLAY_SP);
        typography.tabular(view);
        view.setTag(R.id.reader_metric, Boolean.TRUE);
        return view;
    }

    private AlertDialog showAlert(AlertDialog.Builder builder) {
        return showAlert(builder, null);
    }

    private AlertDialog showAlert(AlertDialog.Builder builder, Runnable onDismiss) {
        AlertDialog dialog = builder.create();
        openAlerts.add(dialog);
        dialog.setOnDismissListener(ignored -> {
            openAlerts.remove(dialog);
            if (onDismiss != null) onDismiss.run();
        });
        dialog.show();
        typography.defaults(dialog.getWindow().getDecorView());
        applyPaletteToAlert(dialog);
        return dialog;
    }

    private void applyPaletteToAlert(Dialog dialog) {
        Window window = dialog.getWindow();
        if (window == null) return;
        fitDialogToPane(window);
        readerTextStyle.watch(window.getDecorView());
        window.setBackgroundDrawable(new ColorDrawable(themeColor(R.color.newspaper_paper)));
        recolorAlertText(window.getDecorView(), themeColor(R.color.newspaper_ink));
    }

    private void recolorAlertText(View view, int ink) {
        if (view instanceof TextView) ((TextView) view).setTextColor(ink);
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                recolorAlertText(group.getChildAt(i), ink);
            }
        }
    }

    private LinearLayout box() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(LaneCardLayout.CARD_PADDING_DP);
        card.setPadding(pad, pad, pad, pad);
        card.setBackground(panelDrawable(palette.stroke()));
        enableSmoothGrowth(card);
        addReveal(card);
        return card;
    }

    private void addReveal(View view) {
        revealStates.put(view, new NewspaperLayoutDecision.RevealOnce());
        view.setAlpha(0f);
    }

    private void setupNewspaper() {
        typography.defaults(screen);
        header = findViewById(R.id.header);
        answers = findViewById(R.id.answers);
        answers.setOrientation(LinearLayout.VERTICAL);
        TextView title = findViewById(R.id.title);
        smallMasthead = title;
        title.setText(getString(R.string.masthead_menu_title, getString(R.string.app_name)));
        title.setContentDescription(getString(R.string.masthead_menu_description,
                getString(R.string.app_name)));
        title.setFocusable(true);
        title.setOnClickListener(view -> toggleMenu());
        title.setAccessibilityDelegate(mastheadButtonRole());
        typography.display(title, COLLAPSED_MASTHEAD_SP);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setMinHeight(dp(48));
        title.setAlpha(0f);
        title.setLayoutParams(new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1.6f));
        ((ViewGroup) status.getParent()).removeView(status);
        status.setPadding(dp(4), 0, dp(4), 0);
        typography.state(status);
        status.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        status.setSingleLine(true);
        status.setEllipsize(TextUtils.TruncateAt.END);
        header.addView(status, 1, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        heatMeter = bodyText("");
        heatMeter.setSingleLine(true);
        heatMeter.setEllipsize(TextUtils.TruncateAt.END);
        heatMeter.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        heatMeter.setPadding(dp(8), dp(4), dp(8), dp(4));
        heatMeter.setVisibility(View.GONE);
        setupLinkBanner();
        // The redesigned masthead carries heat alongside the phone status.
        LinearLayout root = (LinearLayout) screen;
        LinearLayout.LayoutParams heatParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        heatParams.gravity = Gravity.END;
        heatParams.setMarginEnd(dp(4));
        root.addView(heatMeter, root.indexOfChild(header) + 1, heatParams);
        batteryNotice = bodyText("");
        batteryNotice.setPadding(dp(12), 0, dp(12), dp(4));
        batteryNotice.setVisibility(View.GONE);
        batteryNotice.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        root.addView(batteryNotice, root.indexOfChild(heatMeter) + 1,
                new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT));
        info.setLayoutParams(new LinearLayout.LayoutParams(dp(52), dp(48)));
        header.setPadding(dp(12), dp(Space.XS), dp(12), dp(4));
        bigMasthead = displayText(
                getString(R.string.masthead_menu_title, getString(R.string.app_name)),
                MASTHEAD_DISPLAY_SP);
        bigMasthead.setContentDescription(getString(R.string.masthead_menu_description,
                getString(R.string.app_name)));
        bigMasthead.setFocusable(true);
        bigMasthead.setOnClickListener(view -> toggleMenu());
        bigMasthead.setAccessibilityDelegate(mastheadButtonRole());
        bigMasthead.setGravity(Gravity.CENTER_VERTICAL);
        bigMasthead.setMinHeight(dp(48));
        mastheadBlock = new LinearLayout(this);
        mastheadBlock.setOrientation(LinearLayout.VERTICAL);
        mastheadBlock.setPadding(dp(12), 0, dp(12), 0);
        mastheadBlock.addView(bigMasthead);
        dateline = newspaperText("");
        typography.dateline(dateline);
        pcLabelled(dateline, editionLabel());
        mastheadBlock.addView(dateline);
        LinearLayout.LayoutParams mastheadRuleParams = ruleLayoutParams();
        mastheadRuleParams.topMargin = dp(Space.S);
        mastheadRuleParams.bottomMargin = dp(Space.S);
        mastheadBlock.addView(horizontalRule(), mastheadRuleParams);
        mastheadBlock.addOnLayoutChangeListener((view, left, top, right, bottom,
                oldLeft, oldTop, oldRight, oldBottom) -> {
            if (lastCollapseFraction == 0f && bottom > top) {
                expandedMastheadHeightPx = Math.max(expandedMastheadHeightPx, bottom - top);
            }
        });
        ((LinearLayout) screen).addView(mastheadBlock, 0,
                new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT));

        View questionLabel = findViewById(R.id.question_label);
        if (questionLabel != null) questionLabel.setVisibility(View.GONE);
        typography.state(phoneState);
        typography.state(gpuState);
        applyPairingTypography();
        prompt.setSaveEnabled(false);
        prompt.setMinLines(1);
        prompt.setMaxLines(3);
        resultsScroll.setOnTouchListener((view, event) -> {
            int action = event.getActionMasked();
            if (coverMode && action == MotionEvent.ACTION_MOVE) pendingCoverRetryReveal = null;
            if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_MOVE) {
                pageReader.touch(true);
                resultsScroll.removeCallbacks(settleDeviceBand);
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                pageReader.touch(false);
                scheduleDeviceBandSettle();
            }
            return false;
        });
        resultsScroll.setOnScrollChangeListener((view, x, y, oldX, oldY) -> {
            if (pageRestore != null && view.isInLayout()) pageRestore.layoutScrolled(oldY, y);
            if (pendingCoverRetryReveal != null && view.isInLayout()) pendingCoverRetryScrollY = y;
            coverInteractionMs = SystemClock.uptimeMillis();
            setHeaderCollapse(y);
            revealVisible(false);
            syncWorkingAnimation();
            if (pageReader.settles()) scheduleDeviceBandSettle();
        });
        LinearLayout content = findViewById(R.id.content);
        resultsContent = content;
        setupDeviceBand();
        content.removeView(deviceBand);
        content.addView(deviceBand, 0);
        content.removeView(question);
        content.addView(question, 1);
        connectionHelp = outlineButton(getString(R.string.connection_help));
        connectionHelp.setVisibility(View.GONE);
        connectionHelp.setOnClickListener(view -> showConnectionHelp());
        content.addView(connectionHelp);

        LinearLayout phoneCard = findViewById(R.id.phone_card);
        LinearLayout gpuCard = findViewById(R.id.gpu_card);
        TextView phoneHeading = (TextView) phoneCard.getChildAt(0);
        answers.removeView(phoneCard);
        answers.removeView(gpuCard);
        paneViews.put("gpu", prepareArticle("gpu", gpuCard, gpuHeading, gpuState, gpuAnswer));
        paneViews.put("phone", prepareArticle("phone", phoneCard, phoneHeading,
                phoneState, phoneAnswer));
        paneOrder.add("gpu");
        paneOrder.add("phone");
        columns = new LinearLayout(this);
        columns.setOrientation(LinearLayout.HORIZONTAL);
        leftColumn = new LinearLayout(this);
        leftColumn.setOrientation(LinearLayout.VERTICAL);
        rightColumn = new LinearLayout(this);
        rightColumn.setOrientation(LinearLayout.VERTICAL);
        noSelectionCard = box();
        noSelectionMessage = bodyText(getString(R.string.turn_on_model_to_send));
        noSelectionMessage.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        noSelectionCard.addView(noSelectionMessage);
        noSelectionButton = outlineButton(MenuState.MODEL_SELECTION);
        typography.body(noSelectionButton, typography.bodySp());
        noSelectionButton.setOnClickListener(view -> showModelSelection());
        LinearLayout.LayoutParams chooseModelParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        chooseModelParams.topMargin = dp(8);
        noSelectionCard.addView(noSelectionButton, chooseModelParams);
        notesCard = box();
        notes = new LinedNotesEditText(this);
        notes.setId(R.id.notes_editor);
        notes.setSaveEnabled(false);
        notes.setTextColor(themeColor(R.color.newspaper_ink));
        notes.setHintTextColor(themeColor(R.color.you_asked_label));
        typography.body(notes, typography.bodySp());
        notes.setHint(R.string.notes_empty_hint);
        notes.setGravity(Gravity.TOP | Gravity.START);
        notes.setBackgroundColor(themeColor(R.color.newspaper_paper));
        notebookControls = new LinearLayout(this);
        notebookControls.setOrientation(LinearLayout.VERTICAL);
        notebookList = new LinearLayout(this);
        notebookList.setOrientation(LinearLayout.VERTICAL);
        notebookRowsScroll = new ScrollView(this);
        notebookRowsScroll.setFillViewport(false);
        notebookRowsScroll.setNestedScrollingEnabled(false);
        notebookRowsScroll.addView(notebookList);
        notebookHeaderRow = new LinearLayout(this);
        notebookHeaderRow.setOrientation(LinearLayout.HORIZONTAL);
        notebookToolbarRow = new LinearLayout(this);
        notebookToolbarRow.setOrientation(LinearLayout.HORIZONTAL);
        notebookTimeline = outlineButton("");
        notebookTimeline.setId(R.id.notes_timeline);
        notebookTimeline.setContentDescription(getString(R.string.notes_timeline_description));
        notebookTimeline.setFocusable(true);
        notebookTimeline.setClickable(false);
        notebookTimeline.setText(R.string.notes_timeline);
        notebookToolbarRow.addView(notebookTimeline, touchParams());
        notebookTimelineStrip = new HorizontalScrollView(this);
        notebookTimelineStrip.setHorizontalScrollBarEnabled(false);
        notebookTimelineTicks = new LinearLayout(this);
        notebookTimelineTicks.setOrientation(LinearLayout.HORIZONTAL);
        notebookTimelineStrip.addView(notebookTimelineTicks);
        notebookToolbarRow.addView(notebookTimelineStrip, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        notebookTopicChipRow = new LinearLayout(this);
        notebookTopicChipRow.setOrientation(LinearLayout.HORIZONTAL);
        notebookTopicChipRow.setGravity(Gravity.CENTER_VERTICAL);
        notebookTopicChipScroll = new HorizontalScrollView(this);
        notebookTopicChipScroll.setHorizontalScrollBarEnabled(false);
        notebookTopicChipScroll.setFillViewport(false);
        notebookTopicChipScroll.setVisibility(View.GONE);
        notebookTopicChipScroll.addView(notebookTopicChipRow, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT));
        notebookTopicChipScroll.addOnLayoutChangeListener((view, left, top, right, bottom,
                oldLeft, oldTop, oldRight, oldBottom) -> resizeNotesList());
        notebookControls.addView(notebookToolbarRow, touchParams());
        notebookControls.addView(notebookHeaderRow, touchParams());
        notebookControls.addView(notebookTopicChipScroll, touchParams());
        notebookControls.addView(notebookRowsScroll);
        addNotebookButton = outlineButton(getString(R.string.notes_new_notebook));
        addNotebookButton.setId(R.id.notes_new_notebook);
        addNotebookButton.setContentDescription(getString(R.string.notes_new_notebook_description));
        addNotebookButton.setOnClickListener(view -> createNotebook());
        notebookControls.addView(addNotebookButton, touchParams());
        addNoteButton = outlineButton(getString(R.string.notes_new_note));
        addNoteButton.setId(R.id.notes_new_note);
        addNoteButton.setContentDescription(getString(R.string.notes_new_note_description));
        addNoteButton.setOnClickListener(view -> createNote());
        notebookControls.addView(addNoteButton, touchParams());
        rewriteButton = outlineButton(getString(R.string.rewrite_button));
        rewriteButton.setId(R.id.notes_rewrite);
        rewriteButton.setContentDescription(getString(R.string.rewrite_button));
        rewriteButton.setOnClickListener(view -> showRewriteChoices());
        notebookControls.addView(rewriteButton, touchParams());
        notesCard.addView(notebookControls);
        notes.setText(legacyMigrationComplete ? "" : getPreferences(MODE_PRIVATE).getString(
                NotebookMigration.LEGACY_KEY, ""));
        notes.setEnabled(legacyMigrationComplete);
        notes.setContentDescription(getString(legacyMigrationComplete
                ? R.string.notes_editor_description : R.string.notes_migration_blocked));
        notes.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence value, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence value, int start, int before, int count) {
                if (!syncingNoteText) {
                    noteTextRevision++;
                    clearNoteEditorError();
                }
                if (!syncingNoteText && !notesPageEditor) saveActiveNote(value.toString(), false);
            }
            @Override public void afterTextChanged(Editable value) {
                if (noteRewriteAction != null) {
                    noteRewriteAction.setEnabled(!value.toString().trim().isEmpty());
                }
                applyNotesCompact();
            }
        });
        LinearLayout.LayoutParams notesParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        notesCard.addView(notes, notesParams);
        notesCard.removeView(notes);
        notebookControls.removeView(notes);
        notebookControls.addView(notes, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        notebookControls.addOnLayoutChangeListener((view, left, top, right, bottom,
                oldLeft, oldTop, oldRight, oldBottom) -> resizeNotesList());
        notebookHeaderRow.addOnLayoutChangeListener((view, left, top, right, bottom,
                oldLeft, oldTop, oldRight, oldBottom) -> resizeNotesList());
        notebookToolbarRow.addOnLayoutChangeListener((view, left, top, right, bottom,
                oldLeft, oldTop, oldRight, oldBottom) -> resizeNotesList());
        notesNotebookScroll = new ScrollView(this);
        notesNotebookScroll.setFillViewport(false);
        notesCard.removeView(notebookControls);
        notesNotebookScroll.addView(notebookControls);
        notesCard.addView(notesNotebookScroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        renderNotebookList();
        notesCard.setOnDragListener(notesTargetListener());
        applyNotesCompact();
        resultsScroll.post(() -> {
            revealVisible(true);
            initialRevealDone = true;
        });
    }

    private void setupFrontPageChrome() {
        mastheadBlock.setVisibility(View.GONE);
        header.removeAllViews();
        header.setOrientation(LinearLayout.VERTICAL);
        header.setPadding(dp(12), dp(Space.XS), dp(12), dp(Space.XS));
        header.setMinimumHeight(dp(OneLineMastheadPolicy.heightDp(
                getResources().getConfiguration().fontScale)));
        info.setVisibility(View.GONE);
        settings.setVisibility(View.GONE);
        status.setVisibility(View.GONE);
        heatMeter.setVisibility(View.GONE);
        refreshFrontPageMasthead();
        frontDateline = newspaperText("");
        frontDateline.setId(R.id.front_dateline);
        question.setId(R.id.front_question);
        typography.dateline(frontDateline);
        pcLabelled(frontDateline, editionLabel());
        header.addView(frontDateline, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        frontDateline.setVisibility(coverMode ? View.GONE : View.VISIBLE);
        ViewGroup parent = (ViewGroup) deviceBand.getParent();
        int index = parent.indexOfChild(deviceBand);
        parent.removeView(deviceBand);
        refreshFrontPageDeviceBand(ComputerWords.title(ComputerWords.current()), parent, index);
        frontScoreboard = new ScoreboardView(this, typography,
                typography.metrics, themeColor(R.color.newspaper_ink),
                themeColor(R.color.newspaper_ok),
                themeColor(R.color.newspaper_error), row -> ledgerFrame(row.pane,
                        FrameStatePolicy.laneState(row.state), row.state == ScoreboardLedger.State.PAUSED));
        frontScoreboard.setOffline(offline);
        frontScoreboard.setRetriedLane(this::retriedLane);
        frontScoreboard.setPausePrompt(this::pausePrompt);
        frontScoreboard.setReducedMotion(reduceMotionEnabled);
        refreshScoreboardCompact();
        frontScoreboard.setId(R.id.scoreboard);
        frontScoreboard.setAccessibilityPaneTitle(getString(R.string.scoreboard_title));
        frontScoreboard.setRowRetryListener(pane -> retryLane(pane, false));
        frontScoreboard.setRowClickListener(pane -> {
            if (!displayableFoldAnswer(pane)) return;
            if (coverMode) {
                coverExcerptPane = pane;
                expandArticle(pane);
            } else if (panel == DeviceProfile.Kind.FOLD8_OUTER) {
                readingLane = pane;
                expandArticle(pane);
            } else {
                selectReadingLane(pane);
            }
        });
        frontScoreboard.setPadding(0, dp(Space.XS), 0, dp(Space.XS));
        if (foldFrontPage()) {
            setupFoldLedger();
        } else if (FormFactorLayoutPolicy.flipLedgerCover(panel)) {
            setupFlipCoverLedger();
        } else {
            ViewGroup scoreParent = (ViewGroup) deviceBand.getParent();
            boolean questionFirst = (coverMode || DesignTokens.active != null)
                    && question.getParent() == scoreParent;
            int scoreIndex = scoreParent.indexOfChild(questionFirst ? question : deviceBand) + 1;
            scoreParent.addView(frontScoreboard, scoreIndex, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        }
        setupBusSpine(frontScoreboard);
    }

    private void setupFlipCoverLedger() {
        deviceBand.setVisibility(View.GONE);
        question.setVisibility(View.GONE);
        answers.setVisibility(View.GONE);
        flipCoverLabel = labelText(getString(R.string.ledger_cover_status));
        flipCoverBody = bodyText(getString(R.string.ledger_not_measured));
        flipCoverRetry = outlineButton(getString(R.string.lane_retry));
        flipCoverPanel = FlipLedgerPageBuilder.buildCoverPage(this, resultsContent, question,
                flipCoverLabel, flipCoverBody, flipCoverRetry, frontScoreboard,
                panelDrawable(palette.stroke()), getResources().getDisplayMetrics().density);
        resultsContent.addOnLayoutChangeListener((view, left, top, right, bottom,
                oldLeft, oldTop, oldRight, oldBottom) -> hideFlipCoverOverflow());
        flipCoverBody.addOnLayoutChangeListener((view, left, top, right, bottom,
                oldLeft, oldTop, oldRight, oldBottom) -> {
            if (right - left != oldRight - oldLeft && !flipCoverFullBody.isEmpty()) {
                setIfChanged(flipCoverBody, FlipLedgerViews.fitCoverBody(flipCoverBody,
                        flipCoverFullBody, right - left));
            }
        });
        flipCoverPanel.setOnClickListener(view -> {
            if (!flipCoverPane.isEmpty() && displayableFoldAnswer(flipCoverPane)) {
                coverExcerptPane = flipCoverPane;
                expandArticle(flipCoverPane);
            }
        });
        updateFlipCoverLedger(ScoreboardLedger.rows(timingLanes, true));
    }

    private void updateFlipCoverLedger(List<ScoreboardLedger.Row> rows) {
        if (flipCoverPanel == null) return;
        List<ScoreboardLedger.Row> ranked = FlipLedgerPolicy.coverRows(rows, 2);
        ScoreboardLedger.Row row = ranked.isEmpty() ? null : ranked.get(0);
        flipCoverPane = row == null ? "" : row.pane;
        setIfChanged(flipCoverLabel, getString(offline
                ? R.string.ledger_cover_link_offline : row != null
                && row.state == ScoreboardLedger.State.DONE
                ? R.string.ledger_cover_answer : R.string.ledger_cover_status));
        JSONObject answer = row == null ? null : answerOf(snapshot, row.pane);
        String body = FlipLedgerPolicy.coverBody(offline, getString(R.string.ledger_cover_offline),
                row, getString(R.string.ledger_cover_ready),
                answer == null ? "" : answer.optString("text"));
        flipCoverFullBody = body;
        boolean retryable = row != null && (row.state == ScoreboardLedger.State.FAILED
                || row.state == ScoreboardLedger.State.STOPPED);
        Button laneRetry = retryable ? laneRetryButtons.get(row.pane) : null;
        FlipLedgerPageBuilder.updateCoverRetry(flipCoverRetry, row, laneRetry, offline,
                retryable ? view -> retryLane(row.pane, false) : null);
        List<ScoreboardLedger.Row> candidate = FlipLedgerPolicy.coverScoreboardRows(ranked);
        View askView = findViewById(R.id.question_label);
        TextView askLabel = askView instanceof TextView ? (TextView) askView : null;
        Configuration config = getResources().getConfiguration();
        float density = getResources().getDisplayMetrics().density;
        int outerWidth = frontMasthead.getWidth() > 0 ? frontMasthead.getWidth()
                : dp(config.screenWidthDp);
        int width = FlipLedgerPageBuilder.contentWidth(resultsContent, outerWidth);
        boolean showBus = displayLayoutSlot != null && displayLayoutSlot.showsBus();
        flipCoverBudget = FlipLedgerPageBuilder.measuredCoverBudget(frontMasthead,
                composerView(), frontThumbBar, askLabel, resultsContent, flipCoverPanel,
                flipCoverBody, frontScoreboard, showBus ? busSpine : frontScoreboard,
                candidate, body, outerWidth, width,
                dp(config.screenHeightDp),
                resultsScroll == null ? 0 : resultsScroll.getHeight(), collapsedDockReserve(),
                density);
        boolean canOpen = !offline && row != null && displayableFoldAnswer(row.pane);
        flipCoverPanel.setEnabled(canOpen);
        flipCoverPanel.setContentDescription(flipCoverLabel.getText() + ". " + flipCoverFullBody
                + (canOpen ? ". " + getString(R.string.ledger_cover_open_answer) : ""));
    }

    private void hideFlipCoverOverflow() {
        if (DesignTokens.active == null || flipCoverPanel == null || resultsScroll == null) return;
        View surface = displayLayoutSlot != null && displayLayoutSlot.showsBus()
                ? busSpine : frontScoreboard;
        FlipLedgerPageBuilder.hideOverflowingSurface(resultsContent, surface,
                resultsScroll.getHeight());
    }

    private Button busInspectorRetry;
    private ExpandedReaderPosition pendingExpandedReader;

    private void setupBusSpine(View ledger) {
        busSpine = new BusSpineLayout(this, coverMode, stop -> {
            Button retry = laneRetryButtons.get(stop.pane);
            boolean canInspectRetry = retry != null && retry.getVisibility() == View.VISIBLE;
            if (coverMode || panel == DeviceProfile.Kind.FOLD8_OUTER) {
                if (!canInspectRetry && !displayableFoldAnswer(stop.pane)) return;
                if (coverMode) coverExcerptPane = stop.pane;
                else readingLane = stop.pane;
                expandArticle(stop.pane, true);
            } else if (foldSplit() && !canInspectRetry) selectReadingLane(stop.pane);
            else expandArticle(stop.pane, true);
        });
        busSpine.setId(R.id.bus_spine);
        busSpine.useTypography(typography);
        busSpine.setPausePrompt(this::pausePrompt);
        ViewGroup parent = (ViewGroup) ledger.getParent();
        parent.addView(busSpine, parent.indexOfChild(ledger) + 1, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        displayLayoutSlot = new DisplayLayoutSlot(layoutPreference, ledger, busSpine);
        busSpine.addOnLayoutChangeListener((view, left, top, right, bottom,
                oldLeft, oldTop, oldRight, oldBottom) -> {
            if (right - left != oldRight - oldLeft) view.post(this::refreshBusSpine);
        });
        refreshBusSpine();
    }

    private void selectDisplayLayout(LayoutChoice choice) {
        if (displayLayoutSlot == null || choice == layoutPreference.get()) return;
        displayLayoutSlot.select(choice);
        if (displayLayoutSlot.showsBus()) {
            refreshBusSpine();
        } else {
            busSpine.removeCallbacks(busFrame);
            busFramePosted = false;
            if (FormFactorLayoutPolicy.flipLedgerCover(panel)) {
                updateFlipCoverLedger(ScoreboardLedger.rows(timingLanes == null
                        ? Collections.emptyList() : timingLanes, true));
            }
        }
    }

    private void refreshBusSpine() {
        if (displayLayoutSlot == null || !displayLayoutSlot.showsBus()) return;
        List<NewspaperSummary.Lane> lanes = timingLanes == null
                ? Collections.emptyList() : timingLanes;
        BusSpineModel.Stop mac = new BusSpineModel.Stop(BusSpineModel.Kind.MAC_MODEL,
                deviceComputerName.getText().toString(), getString(R.string.answer_waiting),
                "—", 0, "", false, FrameStatePolicy.State.QUEUED);
        List<BusSpineModel.Stop> computers = new ArrayList<>();
        for (NewspaperSummary.Lane lane : lanes) {
            if (!PaneKeys.pc(lane.pane)) continue;
            if (coverMode && !lane.included) continue;
            computers.add(BusSpineModel.fromLane(BusSpineModel.Kind.MAC_MODEL, lane));
        }
        if (!computers.isEmpty()) mac = computers.get(0);
        List<BusSpineModel.Stop> phones = BusSpineModel.phoneStops(lanes, coverMode);
        JSONObject gpu = snapshot == null ? null : snapshot.optJSONObject("gpu");
        JSONObject link = gpu == null ? null : gpu.optJSONObject("link");
        JSONObject pending = link == null ? null : link.optJSONObject("pending");
        String code = textField(pending, "code");
        if (!PairingPrompt.validCode(code)) code = "";
        boolean connected = Boolean.TRUE.equals(cableConnected)
                || cableConnected == null && pcConnection(gpu) == Connection.CONNECTED;
        float fontScale = getResources().getConfiguration().fontScale;
        boolean mixed = layoutPreference.get() == LayoutChoice.MIXED;
        int widthDp = Math.round(busSpine.getWidth() / getResources().getDisplayMetrics().density);
        busSpine.setMixed(mixed, !coverMode && BusSpineModel.parallelGroups(widthDp, fontScale));
        List<BusSpineModel.Stop> stops = mixed ? BusSpineModel.mixed(mac, phones)
                : BusSpineModel.full(mac,
                BusSpineModel.phoneLabel(devicePhoneName.getText(),
                        getString(R.string.bus_phone_label), getString(R.string.device_phone_name)),
                phones, connected, code, pending != null, false);
        if (computers.size() > 1) {
            stops = new ArrayList<>(stops);
            stops.addAll(1, computers.subList(1, computers.size()));
        }
        if (offline) {
            List<BusSpineModel.Stop> retained = new ArrayList<>();
            for (BusSpineModel.Stop stop : stops) {
                retained.add(stop.lastReceived(getString(R.string.stale_snapshot)));
            }
            stops = retained;
        }
        busSpine.setStops(stops, themeColor(R.color.newspaper_ink), themeColor(R.color.newspaper_paper),
                themeColor(R.color.newspaper_ok), themeColor(R.color.newspaper_error),
                fontScale, typography.bodySp(), typography.labelSp());
        updateBusFrames(false);
        if (FormFactorLayoutPolicy.flipLedgerCover(panel)
                && flipCoverUpdateGate.allowsRefresh()) {
            updateFlipCoverLedger(ScoreboardLedger.rows(lanes, true));
        }
    }

    private void updateBusFrames(boolean fromCallback) {
        if (fromCallback) busFramePosted = false;
        if (displayLayoutSlot == null || !displayLayoutSlot.showsBus()) return;
        if (fromCallback && offline) return;
        if (fromCallback && (reduceMotionEnabled || !ValueAnimator.areAnimatorsEnabled())) {
            updateBusFrames(false);
            return;
        }
        boolean animate = false;
        List<BusSpineModel.Stop> stops = busSpine.stops();
        long elapsed = SystemClock.elapsedRealtime();
        for (int i = 0; i < stops.size(); i++) {
            BusSpineModel.Stop stop = stops.get(i);
            if (fromCallback && stop.frameState != FrameStatePolicy.State.ANSWERING) continue;
            if (fromCallback) {
                busSpine.updateFrameAlpha(i, FrameStatePolicy.breathingAlpha(elapsed));
                animate = true;
                continue;
            }
            FrameStatePolicy.Frame frame = ledgerFrame(stop.pane, stop.frameState,
                    stop.frameState == FrameStatePolicy.State.ANSWERING && "Paused".equals(stop.state));
            busSpine.updateFrame(i, frame, retriedLane(stop.pane));
            animate |= frame.animated;
        }
        if (animate && resumed && !busFramePosted && busSpine.isAttachedToWindow()) {
            busFramePosted = true;
            busSpine.postOnAnimation(busFrame);
        }
    }

    private String pausePrompt(String pane) {
        return getString(PaneKeys.pc(pane) && !Boolean.TRUE.equals(cableConnected)
                ? R.string.lane_reconnect_prompt : R.string.lane_resume_prompt);
    }

    private boolean retriedLane(String pane) {
        JSONObject answer = answerOf(snapshot, pane);
        return retriedPreviousIds.containsKey(pane) && (answer == null
                || !answer.optString("id").equals(retriedPreviousIds.get(pane)));
    }

    private FrameStatePolicy.Frame ledgerFrame(String pane, FrameStatePolicy.State state, boolean paused) {
        return FrameStatePolicy.resolve(state,
                reduceMotionEnabled || !ValueAnimator.areAnimatorsEnabled(), paused,
                SystemClock.elapsedRealtime(), 0f);
    }

    private void refreshFrontPageMasthead() {
        if (!frontPageEnabled || header == null || status == null) return;
        String temperature = HeatMeter.known(heatStatus)
                ? getString(HeatMeter.word(heatStatus)) : "";
        if (foldFrontPage()) {
            if (foldStatus == null) {
                TextView title = headingText(getString(R.string.app_name));
                title.setId(R.id.title);
                title.setMinHeight(dp(48));
                title.setGravity(Gravity.CENTER_VERTICAL);
                var logo = getDrawable(R.drawable.ic_opos);
                if (logo != null) {
                    logo.setBounds(0, 0, dp(28), dp(28));
                    title.setCompoundDrawablesRelative(logo, null, null, null);
                    title.setCompoundDrawablePadding(dp(8));
                }
                title.setFocusable(true);
                title.setContentDescription(getString(R.string.masthead_menu_description,
                        getString(R.string.app_name)));
                title.setAccessibilityDelegate(mastheadButtonRole());
                title.setOnClickListener(view -> toggleMenu());
                header.addView(title, 0);
                foldStatus = bodyText("");
                foldStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
                header.addView(foldStatus, 1);
            }
            String state = status.getText().toString().trim();
            String heat = temperature.isEmpty() ? "" : getString(R.string.phone_temperature, temperature);
            setIfChanged(foldStatus, state.isEmpty() ? heat : heat.isEmpty() ? state
                    : getString(R.string.fold_status_temperature, state, heat));
            foldStatus.setContentDescription(state.isEmpty() || heat.isEmpty() ? null
                    : getString(R.string.fold_status_temperature_spoken, state, heat));
            applyTone(foldStatus);
            return;
        }
        String phone = "Phone";
        boolean running = composerStop();
        String mastheadStatus = FormFactorLayoutPolicy.flipLedgerCover(panel)
                && !getString(R.string.phone_service_starting).contentEquals(status.getText())
                ? FlipLedgerPolicy.mastheadStatus(offline, running,
                        getString(R.string.ledger_cover_offline),
                        getString(R.string.lane_answering), getString(R.string.ledger_cover_ready))
                : status.getText().toString();
        if (frontMasthead == null) {
            frontMasthead = new OneLineMasthead(this, mastheadStatus, phone,
                    temperature, palette, getResources().getConfiguration().fontScale);
            frontMasthead.setBackgroundColor(Color.TRANSPARENT);
            frontMasthead.setForeground(new ColorDrawable(Color.TRANSPARENT));
            frontMasthead.setId(R.id.title);
            frontMasthead.setFocusable(true);
            frontMasthead.setClickable(true);
            frontMasthead.setAccessibilityDelegate(mastheadButtonRole());
            frontMasthead.setOnClickListener(view -> toggleMenu());
            android.util.TypedValue selectable = new android.util.TypedValue();
            if (getTheme().resolveAttribute(android.R.attr.selectableItemBackground,
                    selectable, true)) {
                frontMasthead.setForeground(getDrawable(selectable.resourceId));
            }
            header.addView(frontMasthead, 0, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        } else {
            frontMasthead.updateStatus(mastheadStatus, phone, temperature);
            frontMasthead.updateStyle(palette, getResources().getConfiguration().fontScale);
        }
        frontMasthead.setContentDescription(getString(R.string.masthead_menu_description,
                getString(R.string.app_name)) + ". " + mastheadStatus + ". " + phone
                + (temperature.isEmpty() ? "" : " " + temperature));
        if (FormFactorLayoutPolicy.flipLedgerCover(panel)
                && flipCoverUpdateGate.allowsRefresh()) {
            updateFlipCoverLedger(ScoreboardLedger.rows(timingLanes, true));
        }
    }

    private void refreshFrontPageDeviceBand(String computer, ViewGroup parent, int index) {
        if (!frontPageEnabled || parent == null || devicePhoneName == null) return;
        if (frontDeviceBand == null) {
            frontDeviceBand = new DeviceBandLine(this, devicePhoneName.getText().toString(),
                    computer, deviceLinkState, palette,
                    getResources().getConfiguration().fontScale, foldSplit());
            frontDeviceBand.setId(R.id.device_band);
            parent.addView(frontDeviceBand, Math.max(0, Math.min(index, parent.getChildCount())));
            deviceBand = frontDeviceBand;
        } else {
            frontDeviceBand.update(devicePhoneName.getText().toString(), computer,
                    deviceLinkState, palette, getResources().getConfiguration().fontScale);
        }
        if (typography.readerEnabled()) readerTextStyle.apply(frontDeviceBand);
    }

    private void scrollToPane(String pane) {
        PaneViews article = paneViews.get(pane);
        if (article == null || article.card.getVisibility() != View.VISIBLE) return;
        ScrollView scroll = foldReadingScroll == null ? resultsScroll : foldReadingScroll;
        Runnable show = () -> scroll.smoothScrollTo(0,
                Math.max(0, yInScrollContent(article.card, scroll) - dp(Space.S)));
        if (scroll == resultsScroll) {
            scroll.post(show);
            return;
        }
        scroll.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            @Override public boolean onPreDraw() {
                scroll.getViewTreeObserver().removeOnPreDrawListener(this);
                if (pane.equals(readingLane) && article.card.isShown()) {
                    pageReader.nextRestore();
                    show.run();
                }
                return true;
            }
        });
        scroll.invalidate();
    }

    private void selectReadingLane(String pane) {
        if (!displayableFoldAnswer(pane)) return;
        if (foldFrontPage()) {
            readingLane = pane;
            updateFrontPageScoreboard(timingLanes);
        }
        scrollToPane(pane);
    }

    private void setupFoldLedger() {
        if (foldSplit()) {
            LinearLayout split = new LinearLayout(this) {
                @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                    FormFactorLayoutPolicy.FoldWidths widths = FormFactorLayoutPolicy.foldWidths(
                            MeasureSpec.getSize(widthMeasureSpec),
                            MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.UNSPECIFIED,
                            getPaddingLeft() + getPaddingRight(), dp(formFactor.foldGutterDp),
                            dp(formFactor.ledgerWidthDp),
                            DesignTokens.active != null && DesignTokens.active.foldAnswerColumns > 1);
                    foldLedgerScroll.getLayoutParams().width = widths.ledger();
                    foldGutter.getLayoutParams().width = widths.gutter();
                    ViewGroup.LayoutParams spineParams = foldSpine.getLayoutParams();
                    if (spineParams.width != widths.ledgerContent()) {
                        spineParams.width = widths.ledgerContent();
                        foldLedgerScroll.forceLayout();
                    }
                    super.onMeasure(MeasureSpec.makeMeasureSpec(widths.split(), MeasureSpec.EXACTLY),
                            heightMeasureSpec);
                }
            };
            split.setOrientation(LinearLayout.HORIZONTAL);
            foldReadingSplit = split;
            foldLedgerScroll = new ScrollView(this);
            foldReadingScroll = new ScrollView(this);
            // The outer results scroll can still scroll to controls below the split.
            foldLedgerScroll.setNestedScrollingEnabled(true);
            foldReadingScroll.setNestedScrollingEnabled(true);
            foldSpine = new LinearLayout(this);
            foldSpine.setOrientation(LinearLayout.VERTICAL);
            LinearLayout reading = new LinearLayout(this);
            reading.setOrientation(LinearLayout.VERTICAL);
            foldGutter = new View(this);
            foldGutter.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            detach(deviceBand);
            detach(question);
            detach(answers);
            foldSpine.addView(deviceBand);
            foldSpine.addView(frontScoreboard);
            if (DesignTokens.active != null && DesignTokens.active.foldHistory) {
                foldHistory = new LinearLayout(this);
                foldHistory.setOrientation(LinearLayout.VERTICAL);
                foldHistory.setPadding(0, dp(Space.XL), 0, dp(Space.S));
                foldSpine.addView(foldHistory, new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
                fillFoldHistory();
            }
            reading.addView(question);
            reading.addView(answers);
            foldLedgerScroll.addView(foldSpine, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.TOP | Gravity.START));
            foldReadingScroll.addView(reading);
            if (DesignTokens.active != null) {
                reading.post(() -> reading.setPadding(0, 0, 0, collapsedDockReserve() + dp(Space.S)));
            }
            split.addView(foldLedgerScroll, new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.MATCH_PARENT));
            split.addView(foldGutter, new LinearLayout.LayoutParams(0, 1));
            split.addView(foldReadingScroll,
                    new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f));
            resultsContent.addView(split, 0, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp(getResources().getConfiguration().screenHeightDp)));
        } else {
            View lead = panel == DeviceProfile.Kind.FOLD8_OUTER || DesignTokens.active != null
                    ? question : deviceBand;
            resultsContent.addView(frontScoreboard, resultsContent.indexOfChild(lead) + 1);
            if (DesignTokens.active != null && DesignTokens.active.foldHistory) {
                foldHistory = new LinearLayout(this);
                foldHistory.setOrientation(LinearLayout.VERTICAL);
                foldHistory.setPadding(0, dp(Space.XL), 0, dp(Space.S));
                resultsContent.addView(foldHistory, resultsContent.indexOfChild(frontScoreboard) + 1,
                        new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                                LinearLayout.LayoutParams.WRAP_CONTENT));
                fillFoldHistory();
            }
        }
        resultsScroll.addOnLayoutChangeListener((view, left, top, right, bottom,
                oldLeft, oldTop, oldRight, oldBottom) -> {
            if (bottom - top != oldBottom - oldTop) {
                view.post(this::refreshFoldLayout);
            }
        });
    }

    private void refreshFoldLayout() {
        if (recreating || frontScoreboard == null) return;
        Configuration config = getResources().getConfiguration();
        DeviceProfile profile = currentDeviceProfile(config);
        int height = resultsScroll.getHeight();
        int available = height > 0 ? Math.round(height / profile.density) : config.screenHeightDp;
        FormFactorLayoutPolicy.Result result = FormFactorLayoutPolicy.resolve(profile, available);
        refreshScoreboardCompact(FormFactorLayoutPolicy.foldSplit(panel, result.layout));
        if (result.layout != formFactor.layout) return;
        boolean widthBudgetChanged = result.ledgerWidthDp != formFactor.ledgerWidthDp
                || result.foldGutterDp != formFactor.foldGutterDp;
        formFactor = result;
        if (foldSplit()) {
            if (widthBudgetChanged) foldReadingSplit.requestLayout();
            ViewGroup.LayoutParams splitParams = foldReadingSplit.getLayoutParams();
            int paneHeight = height - resultsContent.getPaddingTop() - resultsContent.getPaddingBottom()
                    - resultsScroll.getPaddingTop() - resultsScroll.getPaddingBottom();
            if (paneHeight > 0 && splitParams.height != paneHeight) {
                splitParams.height = paneHeight;
                foldReadingSplit.setLayoutParams(splitParams);
            }
        }
    }

    private void refreshScoreboardCompact() {
        refreshScoreboardCompact(foldSplit());
    }

    private void refreshScoreboardCompact(boolean split) {
        if (frontScoreboard != null) {
            frontScoreboard.setCompact(DesignTokens.active != null && !split);
        }
    }

    private void updateFrontPageScoreboard(List<NewspaperSummary.Lane> lanes) {
        if (frontScoreboard == null) return;
        if (lanes == null) lanes = Collections.emptyList();
        boolean flipLedger = FormFactorLayoutPolicy.flipLedgerCover(panel)
                || FormFactorLayoutPolicy.flipLedgerInner(panel);
        List<ScoreboardLedger.Row> rows = ScoreboardLedger.rows(lanes, flipLedger);
        if (FormFactorLayoutPolicy.flipLedgerCover(panel)
                && flipCoverUpdateGate.allowsRefresh()) {
            updateFlipCoverLedger(rows);
        } else if (!FormFactorLayoutPolicy.flipLedgerCover(panel)) {
            frontScoreboard.setRows(ScoreboardLedger.display(rows, coverMode));
        }
        frontScoreboard.setPhoneLaneQueued(FormFactorLayoutPolicy.flipLedgerCover(panel) ? false
                : ScoreboardLedger.phoneLaneQueued(rows));
        boolean singleAnswer = foldFrontPage() && !(DesignTokens.active != null
                && DesignTokens.active.foldAllAnswers
                && (foldSplit() || FormFactorLayoutPolicy.flipLedgerInner(panel)));
        String visibleLane = readingLane;
        if (singleAnswer) {
            if (!displayableFoldAnswer(visibleLane)) {
                visibleLane = "";
                for (ScoreboardLedger.Row row : rows) {
                    if (displayableFoldAnswer(row.pane)) {
                        visibleLane = row.pane;
                        if (readingLane.isEmpty()) readingLane = visibleLane;
                        break;
                    }
                }
            }
        }
        List<FlipLedgerPageBuilder.InnerAnswer> innerAnswers = new ArrayList<>();
        for (PaneViews article : paneViews.values()) {
            ScoreboardLedger.Row row = null;
            for (ScoreboardLedger.Row candidate : rows) {
                if (candidate.pane.equals(article.pane)) { row = candidate; break; }
            }
            boolean active = row != null && displayableFoldAnswer(article.pane);
            boolean showCard = active && !coverMode && panel != DeviceProfile.Kind.FOLD8_OUTER
                    && (!singleAnswer || article.pane.equals(visibleLane));
            innerAnswers.add(new FlipLedgerPageBuilder.InnerAnswer(article.card, article.kicker,
                    row == null ? null : paneKicker(article.pane, ComputerWords.current()),
                    showCard));
            if (row == null) continue;
            setIfChanged(article.heading, row.model);
            article.heading.setContentDescription(row.accessibilityLabel);
            article.heading.setVisibility(View.VISIBLE);
            article.heading.setSingleLine(false);
            article.heading.setMaxLines(Integer.MAX_VALUE);
            article.heading.setEllipsize(null);
            String words = getResources().getQuantityString(R.plurals.answer_comparison_words,
                    row.words, row.words);
            String elapsed = row.bylineElapsedText();
            String metrics = ScoreboardView.comparisonByline(this, row.where, elapsed, words);
            if (!metrics.contentEquals(article.byline.getText())
                    || typography.readerEnabled() != (article.byline.getText() instanceof Spanned)) {
                article.byline.setText(typography.metricText(metrics, elapsed, words));
            }
            article.byline.setVisibility(View.VISIBLE);
            article.byline.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            article.byline.setTextColor(row.state == ScoreboardLedger.State.DONE
                    && DesignTokens.active == null ? Color.WHITE : parseHex(palette.label()));
            if (article.pane.equals(expandedPane) && expandedByline != null) {
                setIfChanged(expandedTitle, row.model);
                copyByline(expandedByline, article.byline);
            }
            article.state.setVisibility(View.GONE);
            article.speed.setVisibility(View.GONE);
            article.workingRow.setVisibility(View.GONE);
        }
        FlipLedgerPageBuilder.updateInnerPage(innerAnswers,
                FormFactorLayoutPolicy.flipLedgerInner(panel));
        refreshFoldAnswerColumns();
        syncLedgerRetries();
        refreshBusSpine();
    }

    private boolean displayableFoldAnswer(String pane) {
        if (pane.isEmpty()) return false;
        JSONObject answer = answerOf(snapshot, pane);
        if (answer == null || !answerShown(pane, answer)) return false;
        String state = answer.optString("state");
        return !"queued".equals(state) && !"waiting".equals(state)
                && (coverMode || !"loading".equals(state)
                    || AnswerDisplay.retainsLoadingPrefix(pane, state,
                            AnswerDisplay.text(pane, answer.optString("text"))));
    }

    private int answerBodySp() {
        if (!foldFrontPage()) return typography.bodySp();
        // The policy returns a scaled target. TextView applies the system scale to SP.
        float fontScale = getResources().getConfiguration().fontScale;
        return Math.round(formFactor.bodyTextSp / Math.max(0.8f, Math.min(fontScale, 1.5f)));
    }

    /** Give the title, live state, and controls their own width on the inner screen. */
    private void stackLargeFontHeader() {
        header.setOrientation(LinearLayout.VERTICAL);
        smallMasthead.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        smallMasthead.setSingleLine(false);
        smallMasthead.setMaxLines(Integer.MAX_VALUE);
        smallMasthead.setEllipsize(null);
        status.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        status.setPadding(0, dp(Space.XS), 0, dp(Space.XS));
        status.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        status.setSingleLine(false);
        status.setMaxLines(Integer.MAX_VALUE);
        status.setEllipsize(null);

        header.removeView(info);
        header.removeView(settings);
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams actionsParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        actionsParams.topMargin = dp(8);
        header.addView(actions, actionsParams);
        info.setMinHeight(dp(48));
        settings.setMinHeight(dp(48));
        info.setSingleLine(false);
        settings.setSingleLine(false);
        info.setMaxLines(Integer.MAX_VALUE);
        settings.setMaxLines(Integer.MAX_VALUE);
        info.setEllipsize(null);
        settings.setEllipsize(null);
        actions.addView(info, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams settingsParams = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        settingsParams.leftMargin = dp(12);
        actions.addView(settings, settingsParams);
    }

    private void toggleMenu() {
        if (menuPopup != null && menuPopup.isShowing()) {
            menuPopup.dismiss();
            return;
        }
        menuState.toggle();
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        int stroke = cardStrokePx();
        list.setPadding(stroke, stroke, stroke, stroke);
        list.setBackgroundResource(R.drawable.newspaper_panel);
        int[] menuLabels = {
                R.string.model_selection_title, R.string.history_title,
                R.string.settings, R.string.quit_action
        };
        for (int i = 0; i < MenuState.ENTRIES.size(); i++) {
            final int index = i;
            TextView item = bodyText(getString(menuLabels[i]));
            item.setGravity(Gravity.CENTER_VERTICAL);
            item.setPadding(dp(16), 0, dp(16), 0);
            item.setBackgroundColor(themeColor(R.color.newspaper_paper));
            item.setFocusable(true);
            item.setOnClickListener(view -> {
                String choice = menuState.select(index);
                if (menuPopup != null) menuPopup.dismiss();
                if (choice == null) return;
                switch (choice) {
                    case MenuState.MODEL_SELECTION: showModelSelection(); break;
                    case "History": showHistory(); break;
                    case "Settings": showSettings(); break;
                    case "Quit": confirmQuit(); break;
                    default: throw new AssertionError(choice);
                }
            });
            list.addView(item, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(52)));
            if (i < MenuState.ENTRIES.size() - 1) {
                list.addView(horizontalRule(), ruleLayoutParams());
            }
        }
        int menuWidth = dp(232);
        int menuHeight = dp(52) * MenuState.ENTRIES.size() + stroke * (MenuState.ENTRIES.size() + 1);
        int menuOffset = dp(12);
        int menuOffsetY = 0;
        View menuContent = list;
        if (windowSplit != null) {
            WindowSizeClass.Pane pane = windowSplit.primaryPane();
            int[] anchor = new int[2];
            header.getLocationInWindow(anchor);
            menuWidth = Math.min(menuWidth, pane.widthPx());
            int menuLeft = Math.max(pane.leftPx(), Math.min(anchor[0] + menuOffset,
                    pane.rightPx() - menuWidth));
            menuOffset = menuLeft - anchor[0];
            if (windowSplit.orientation() == WindowSizeClass.Orientation.HORIZONTAL) {
                if (menuHeight > pane.heightPx()) {
                    menuHeight = pane.heightPx();
                    ScrollView scroll = new ScrollView(this);
                    scroll.setFillViewport(true);
                    scroll.addView(list);
                    menuContent = scroll;
                }
                int anchorBottom = anchor[1] + header.getHeight();
                int menuTop = Math.max(pane.topPx(), Math.min(anchorBottom, pane.bottomPx() - menuHeight));
                menuOffsetY = menuTop - anchorBottom;
            }
        }
        PopupWindow popup = new PopupWindow(menuContent, menuWidth, menuHeight, true);
        menuPopup = popup;
        popup.setBackgroundDrawable(new ColorDrawable(themeColor(R.color.newspaper_paper)));
        popup.setOutsideTouchable(true);
        popup.setElevation(0);
        popup.setAnimationStyle(0); // Plain show/hide also respects zero animator scale.
        popup.setOnDismissListener(() -> {
            menuState.dismiss();
            if (menuPopup == popup) menuPopup = null;
        });
        if (typography.readerEnabled()) readerTextStyle.apply(list);
        if (windowSplit == null) popup.showAsDropDown(header, menuOffset, 0);
        else popup.showAsDropDown(header, menuOffset, menuOffsetY, Gravity.LEFT);
    }

    private View.AccessibilityDelegate mastheadButtonRole() {
        return new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host,
                    AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName(Button.class.getName());
                info.setClickable(true);
            }
        };
    }

    private PaneViews prepareArticle(String pane, LinearLayout card, TextView heading,
                                     TextView stateView, TextView answerView) {
        int pad = dp(LaneCardLayout.CARD_PADDING_DP);
        card.setPadding(pad, pad, pad, pad);
        card.setBackground(panelDrawable(palette.stroke()));
        typography.headline(heading, typography.headingSp());
        typography.state(stateView);
        typography.tabular(stateView);
        stateView.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        TextView kicker = labelText(paneKicker(pane, ComputerWords.current()));
        if (PaneKeys.pc(pane)) pcLabelled(kicker, PaneKeys.kicker(pane, ComputerWords.PC));
        typography.kicker(kicker);
        card.addView(kicker, 0);
        TextView byline = bylineText("");
        typography.byline(byline);
        byline.setIncludeFontPadding(true);
        byline.setPadding(0, dp(Space.XS), 0, dp(Space.XS));
        byline.setTextColor(themeColor(R.color.newspaper_ink));
        card.addView(byline, 2);
        TextView speed = stateText("");
        speed.setTag(R.id.reader_metric, Boolean.TRUE);
        typography.state(speed);
        speed.setVisibility(View.GONE);
        card.addView(speed, 4);
        card.removeView(answerView);
        typography.body(answerView, typography.bodySp());
        if (coverMode) {
            answerView.setMaxLines(5);
            answerView.setEllipsize(TextUtils.TruncateAt.END);
        }
        LinearLayout.LayoutParams bodyParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        bodyParams.topMargin = dp(Space.S);
        card.addView(answerView, bodyParams);
        // No inner ScrollView: the card grows with the answer; the page scrolls.
        PaneViews paneView = new PaneViews(pane, card, kicker, heading, byline,
                stateView, speed, answerView, null);
        paneView.titleRow = FlipLedgerPageBuilder.innerTitleRow(this, card, heading);
        paneView.working = workingLine(stateView, paneView);
        paneView.workingCount = workingCountLine();
        paneView.workingRow = new LinearLayout(this);
        paneView.workingRow.setOrientation(LinearLayout.HORIZONTAL);
        paneView.workingRow.setGravity(Gravity.CENTER_VERTICAL);
        paneView.workingRow.setVisibility(View.GONE);
        paneView.workingRow.addView(paneView.working,
                new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT));
        paneView.workingRow.addView(paneView.workingCount,
                new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        int stateIndex = card.indexOfChild(stateView);
        ViewGroup.MarginLayoutParams stateMargins =
                (ViewGroup.MarginLayoutParams) stateView.getLayoutParams();
        LinearLayout.LayoutParams workingMargins = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        workingMargins.setMargins(stateMargins.leftMargin, stateMargins.topMargin,
                stateMargins.rightMargin, stateMargins.bottomMargin);
        card.addView(paneView.workingRow, stateIndex >= 0 ? stateIndex + 1 : card.getChildCount(),
                workingMargins);
        card.addOnLayoutChangeListener((view, left, top, right, bottom,
                oldLeft, oldTop, oldRight, oldBottom) -> syncWorkingAnimation());
        View.OnClickListener open = view -> {
            if (pane.equals(suppressArticleClick)) {
                suppressArticleClick = null;
                return;
            }
            expandArticle(pane);
        };
        // The heading is the one TalkBack action. Touch can open the card elsewhere too.
        card.setOnClickListener(open);
        card.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        heading.setMinHeight(dp(48));
        heading.setGravity(Gravity.CENTER_VERTICAL);
        heading.setFocusable(true);
        heading.setOnClickListener(open);
        answerView.setOnClickListener(open);
        enableSmoothGrowth(card);
        // The split reader scrolls independently of the outer reveal listener.
        if (!foldSplit()) addReveal(card);
        paneView.recoveryPrompt = bylineText("");
        paneView.recoveryPrompt.setVisibility(View.GONE);
        card.addView(paneView.recoveryPrompt, card.indexOfChild(paneView.workingRow) + 1);
        addLaneRetryButton(pane, card, paneView.recoveryPrompt);
        wireNotesDrag(paneView);
        return paneView;
    }

    private PaneViews createExtraArticle(String pane) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        TextView heading = headingText(PaneKeys.fallbackLabel(pane));
        TextView stateView = stateText(getString(R.string.checking));
        stateView.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        TextView answerView = bodyText("");
        answerView.setTextIsSelectable(true);
        card.addView(heading);
        card.addView(stateView);
        card.addView(answerView);
        return prepareArticle(pane, card, heading, stateView, answerView);
    }

    private static int[] lineTops(TextView answer) {
        Layout layout = answer.getLayout();
        if (layout == null || layout.getLineCount() == 0) return new int[]{0};
        int[] tops = new int[layout.getLineCount()];
        for (int i = 0; i < tops.length; i++) tops[i] = layout.getLineTop(i);
        return tops;
    }

    private static int snappedScrollY(ScrollView scroll, TextView answer, int wanted) {
        int max = ScrollPolicy.maxScroll(answer.getHeight(), scroll.getHeight(),
                scroll.getPaddingTop(), scroll.getPaddingBottom());
        return ScrollPolicy.targetScroll(wanted, max, lineTops(answer));
    }

    private static int snappedScrollY(ScrollView scroll, AnswerBlocksView blocks, int wanted) {
        int max = ScrollPolicy.maxScroll(blocks.view().getHeight(), scroll.getHeight(),
                scroll.getPaddingTop(), scroll.getPaddingBottom());
        return ScrollPolicy.targetScroll(wanted, max, blocks.lineTops());
    }

    private void alignArticleScroll(PaneViews article, boolean textChanged,
                                    boolean reachedDone, boolean reachedPaused) {
        if (article.bodyScroll == null) return;
        if (!ScrollPolicy.shouldAlign(textChanged, reachedDone, reachedPaused,
                article.touching)) return;
        String id = article.renderedAnswerId;
        article.bodyScroll.post(() -> {
            if (!id.equals(article.renderedAnswerId)) return;
            int wanted;
            if ("done".equals(article.lastRenderedState)) {
                wanted = article.userScrolled ? article.bodyScroll.getScrollY() : 0;
            } else if ("paused".equals(article.lastRenderedState)) {
                wanted = article.bodyScroll.getScrollY();
            } else if (textChanged && article.follow.following()) {
                wanted = Integer.MAX_VALUE;
            } else return;
            article.programmaticScroll = true;
            article.bodyScroll.scrollTo(0, snappedScrollY(
                    article.bodyScroll, article.answer, wanted));
            article.programmaticScroll = false;
        });
    }

    /**
     * removeAllViews() on a group with a LayoutTransition parks every child in that group's
     * disappearing list with its animation still running. The cards are then re-added, and when
     * the old animation ends the group clears the card's parent while the card sits in the
     * group's child array. The next accessibility traversal (TalkBack, uiautomator) then throws
     * "parameter must be a descendant of this view" and kills the app. Dropping the transition
     * first cancels those animations, so nothing stale can outlive the re-add.
     */
    private static void removeAllViewsNow(ViewGroup group) {
        LayoutTransition transition = group.getLayoutTransition();
        if (transition != null) group.setLayoutTransition(null);
        group.removeAllViews();
        if (transition != null) group.setLayoutTransition(transition);
    }

    private static void detach(View view) {
        if (view.getParent() instanceof ViewGroup) {
            ViewGroup parent = (ViewGroup) view.getParent();
            parent.removeView(view);
            // A LayoutTransition keeps a removed child attached until its animation ends, so
            // re-adding it elsewhere (the stopped lane's Retry) threw "already has a parent".
            parent.endViewTransition(view);
        }
    }

    /** The NOTES card shrinks to its content: one short line when empty, no reserved height. */
    private void applyNotesCompact() {
        if (notes == null || notesCard == null) return;
        if (!notesPageEditor) notes.setMinHeight(dp(NotesCompact.editorMinDp(notes.getText())));
        if (notesNotebookScroll != null) {
            notesNotebookScroll.setFillViewport(coverMode
                    && notesSheetState != NotesSheet.State.COLLAPSED);
        }
        if (notesDock == null || notesDock.getVisibility() != View.VISIBLE) {
            notesCard.setMinimumHeight(dp(NotesCompact.cardMinDp(notes.getText())));
        } else {
            notesCard.setMinimumHeight(0);
        }
        updateNotesTab();
    }

    private LinearLayout.LayoutParams touchParams() {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(Space.XS);
        return params;
    }

    private LinearLayout.LayoutParams weightedTouchParams() {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        params.topMargin = dp(Space.XS);
        return params;
    }

    private void renderNotebookList() {
        notebookRailItems = Collections.emptyList();
        notebookRailChats = null;
        notebookRailRowTops = new int[0];
        if (notebookStore == null || notebookList == null) {
            updateNotebookRail();
            return;
        }
        flushPendingNoteSave();
        if (!emptyNoteCleanupComplete) {
            notebookStore.deleteExactEmptyNotes();
            emptyNoteCleanupComplete = true;
        }
        notebookList.removeAllViews();
        notebookRailRowIds.clear();
        notebookRailRows.clear();
        pendingRailJump = null;
        noteRowLabels.clear();
        notebookHeaderRow.removeAllViews();
        List<NotebookStore.Notebook> books = notebookStore.notebooks();
        if (books.isEmpty()) {
            NotebookMigration.createDefault(notebookStore, notebookChats, notebookMemory, notebookCorrections,
                    System.currentTimeMillis());
        }
        ensureHomeNotebook();
        books = notebookStore.notebooks();
        NotebookStore.Notebook active = null;
        for (NotebookStore.Notebook book : books) {
            if (book.id.equals(activeNotebookId)) active = book;
        }
        if (active == null && !books.isEmpty()) {
            active = books.get(0);
            activeNotebookId = active.id;
        }
        if (active != null) {
            String scope = TopicEntries.notebookScope(active.id);
            if (!scope.equals(renderedNotebookScope)) {
                if (!renderedNotebookScope.isEmpty()) topicChipRow.resetSelection(renderedNotebookScope);
                topicChipRow.resetSelection(scope);
                renderedNotebookScope = scope;
            }
            notebookPickerButton = outlineButton(active.title);
            notebookPickerButton.setId(R.id.notes_notebook_picker);
            notebookPickerButton.setContentDescription(getString(R.string.notes_choose_notebook,
                    active.title));
            notebookPickerButton.setSingleLine(true);
            notebookPickerButton.setEllipsize(TextUtils.TruncateAt.END);
            notebookPickerButton.setOnClickListener(view -> chooseNotebook());
            notebookHeaderRow.addView(notebookPickerButton, touchParams());
            List<NotebookStore.Note> rows = NotesListRows.visible(
                    notebookStore.notes(activeNotebookId), noteUndoQueue.value());
            latestNotebookRows = rows;
            noteCache.clear();
            for (NotebookStore.Note note : rows) noteCache.put(note.id, note);
            if (activeNoteId.isEmpty() && !rows.isEmpty()) {
                activeNoteId = rows.get(0).id;
                setNoteTextFromStore(rows.get(0).text);
            }
            if (notesPageRoot == null) {
                notebookTimelineFullLabel = rows.isEmpty() ? getString(R.string.notes_timeline_empty)
                        : timelineLabel(rows);
                notebookTimeline.setText(notebookTimelineFullLabel);
            }
            noteRows.clear();
            boolean showNotes = NotebookTabs.showNotes(notebookTabRow != null, notesPageEditor, notebookTab);
            boolean latestOnly = notesPageRoot != null && NotesPageLayout.latestOnly(panel);
            renderNotebookTabs(active.id, rows, showNotes, latestOnly);
            if (showNotes) renderNotebookNoteRows(rows);
            refreshNotebookTopics(active, rows);
            if (!notesPageEditor && !activeNoteId.isEmpty()) {
                for (NotebookStore.Note note : rows) {
                    if (note.id.equals(activeNoteId)) {
                        if (!notes.getText().toString().equals(note.text)) {
                            setNoteTextFromStore(note.text);
                        }
                        break;
                    }
                }
            }
        } else {
            updateNotebookRail();
            latestNotebookRows = Collections.emptyList();
            if (notebookTopicChipScroll != null) notebookTopicChipScroll.setVisibility(View.GONE);
        }
        applyCoverNotesControls();
        if (notesPageRoot != null) {
            NotebookStore.Notebook pageActive = activeNotebook();
            if (notesPageHeader != null && pageActive != null) {
                TextView name = (TextView) notesPageHeader.getChildAt(1);
                name.setText(pageActive.title);
                name.setContentDescription(getString(R.string.notes_choose_notebook, pageActive.title));
            }
            notebookHeaderRow.setVisibility(View.GONE);
            notebookToolbarRow.setVisibility(View.GONE);
            if (typography.readerEnabled()) readerTextStyle.apply(notesPageRoot);
            addNotebookButton.setVisibility(View.GONE);
            rewriteButton.setVisibility(View.GONE);
        }
    }

    private void renderNotebookTabs(String notebookId, List<NotebookStore.Note> notes,
                                    boolean showNotes, boolean latestOnly) {
        if (notebookTabRow == null) {
            updateNotebookRail();
            return;
        }
        List<NotebookChats.Entry> chats = NotebookTabs.readOrUnknown(
                () -> notebookChats.measuredChats(notebookId));
        String memory = NotebookTabs.readOrUnknown(() -> notebookMemory.read(notebookId));
        String unknown = getString(R.string.notebook_not_measured);
        String memoryCount = unknown;
        if (memory != null) {
            int bytes = NotebookMemory.bytes(memory);
            memoryCount = getResources().getQuantityString(R.plurals.notebook_memory_bytes,
                    bytes, String.valueOf(bytes));
        }
        updateNotebookTab(NotebookTabs.Tab.NOTES, R.string.notebook_notes, String.valueOf(notes.size()));
        updateNotebookTab(NotebookTabs.Tab.CHATS, R.string.notebook_chats,
                chats == null ? unknown : String.valueOf(chats.size()));
        updateNotebookTab(NotebookTabs.Tab.MEMORY, R.string.notebook_memory, memoryCount);
        boolean buildRail = notebookTab != NotebookTabs.Tab.MEMORY
                && (!notesPageEditor || NotesPageLayout.split(panel, formFactor.layout));
        boolean showChats = !showNotes && notebookTab == NotebookTabs.Tab.CHATS;
        Map<String, HistoryStore.Issue> issuesById = null;
        if ((buildRail || showChats) && chats != null) {
            if (chats.isEmpty()) {
                issuesById = Collections.emptyMap();
            } else {
                if (!notebookChatHistoryLoaded) {
                    notebookChatHistory = NotebookTabs.chatHistory(historyStore);
                    notebookChatHistoryLoaded = true;
                }
                issuesById = notebookChatHistory;
            }
        }
        if (buildRail) {
            List<NotebookChats.Entry> availableChats = new ArrayList<>();
            if (issuesById != null) {
                for (NotebookChats.Entry chat : chats) {
                    if (issuesById.containsKey(chat.chatId)) availableChats.add(chat);
                }
            }
            notebookRailChats = availableChats;
            refreshNotebookRailItems(notes, latestOnly);
        } else {
            notebookRailChats = null;
        }
        updateNotebookRail();
        if (showNotes) return;
        if (showChats) {
            renderNotebookChats(notebookId, chats, issuesById);
        } else {
            renderNotebookMemory(notebookId, memory);
        }
    }

    private void addNotebookTab(NotebookTabs.Tab tab) {
        Button button = outlineButton("");
        button.setPadding(dp(Space.XS), dp(Space.XS), dp(Space.XS), dp(Space.XS));
        button.setMinimumWidth(dp(48));
        button.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host,
                    AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setCollectionItemInfo(AccessibilityNodeInfo.CollectionItemInfo.obtain(
                        0, 1, tab.ordinal(), 1, false, host.isSelected()));
            }
        });
        button.setOnClickListener(view -> selectNotebookTab(tab));
        notebookTabRow.addView(button, weightedTouchParams());
    }

    private void selectNotebookTab(NotebookTabs.Tab tab) {
        if (notebookTabRow == null || notebookTab == tab) return;
        notebookTab = tab;
        renderNotebookList();
        setNoteEditorVisible(false);
        notebookRowsScroll.scrollTo(0, 0);
    }

    /** Rebuilds the rail from the notes the selected topic chip leaves on screen. */
    private void refreshNotebookRailItems(List<NotebookStore.Note> allRows, boolean latestOnly) {
        if (notebookRailChats == null) return;
        List<NotebookStore.Note> visible = TopicEntries.filterItems(topicChipRow,
                TopicEntries.notebookScope(activeNotebookId), allRows, note -> note.id, id -> true);
        List<NotebookStore.Note> reachable =
                latestOnly && !visible.isEmpty() ? visible.subList(0, 1) : visible;
        notebookRailItems = NotebookChats.timeline(reachable, notebookRailChats);
    }

    private void addNotebookRailRow(String id, View row) {
        notebookRailRowIds.add(id);
        notebookRailRows.add(row);
    }

    private void updateNotebookRail() {
        if (notebookRail == null) return;
        boolean visible = notesListViewport.getVisibility() == View.VISIBLE
                && !notebookRailItems.isEmpty();
        notebookRail.setItems(visible ? notebookRailItems : Collections.emptyList());
        notebookRail.setVisibility(visible ? View.VISIBLE : View.GONE);
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) notebookRowsScroll.getLayoutParams();
        int margin = visible ? notebookRail.getMinimumWidth() : 0;
        if (params.getMarginEnd() != margin) {
            params.setMarginEnd(margin);
            notebookRowsScroll.setLayoutParams(params);
        }
    }

    private void jumpNotebookRail(int index) {
        if (notebookRail.getVisibility() != View.VISIBLE
                || index < 0 || index >= notebookRailItems.size()) return;
        NotebookTimeline.Item item = notebookRailItems.get(index);
        NotebookTabs.Tab tab = TimelinePlacement.targetTab(item);
        Runnable jump = () -> {
            selectNotebookTab(tab);
            pendingRailJump = item;
            layoutNotebookRail();
        };
        if (notesPageEditor && notebookTab != tab) navigateNotes(jump);
        else jump.run();
    }

    private void layoutNotebookRail() {
        if (notebookRail == null || notebookList.isLayoutRequested()
                || notebookRowsScroll.isLayoutRequested()) return;
        boolean visible = notebookRail.getVisibility() == View.VISIBLE && !notebookRailRows.isEmpty();
        // Give the last row enough space below it to reach the top of the viewport.
        int bottomPadding = 0;
        if (visible) {
            View last = notebookRailRows.get(notebookRailRows.size() - 1);
            int contentHeight = notebookList.getHeight() - notebookList.getPaddingBottom();
            bottomPadding = Math.max(0, notebookRowsScroll.getHeight()
                    - (contentHeight - last.getTop()));
        }
        if (bottomPadding != notebookList.getPaddingBottom()) {
            notebookList.setPadding(0, 0, 0, bottomPadding);
            return;
        }
        if (notesListViewport.getVisibility() != View.VISIBLE) return;
        int scrollY = pendingNotebookScrollY;
        pendingNotebookScrollY = -1;
        if (visible) {
            if (notebookRailRowTops.length != notebookRailRows.size()) {
                notebookRailRowTops = new int[notebookRailRows.size()];
            }
            for (int i = 0; i < notebookRailRowTops.length; i++) {
                notebookRailRowTops[i] = notebookRailRows.get(i).getTop();
            }
            if (pendingRailJump != null) {
                int row = TimelinePlacement.rowIndex(pendingRailJump, notebookTab, notebookRailRowIds);
                if (row >= 0) scrollY = TimelineRail.scrollTo(notebookRailRowTops, row);
            }
        }
        pendingRailJump = null;
        if (scrollY >= 0) notebookRowsScroll.scrollTo(0, scrollY);
        syncNotebookRail();
    }

    private void syncNotebookRail() {
        if (notebookRail == null || notebookRail.getVisibility() != View.VISIBLE) return;
        int row = TimelinePlacement.firstVisibleIndex(notebookRowsScroll.getScrollY(), notebookRailRowTops);
        if (row < 0 || row >= notebookRailRowIds.size()) return;
        int index = TimelinePlacement.timelineIndex(notebookRailItems, notebookTab,
                notebookRailRowIds.get(row));
        if (index >= 0) notebookRail.setFirstVisible(index);
    }

    private void updateNotebookTab(NotebookTabs.Tab tab, int title, String count) {
        Button button = (Button) notebookTabRow.getChildAt(tab.ordinal());
        String name = getString(title);
        String label = getString(R.string.notebook_tab_count, name, count);
        if (!TextUtils.equals(button.getText(), label)) {
            button.setText(label);
            button.setContentDescription(getString(R.string.notebook_tab_description, name, count));
        }
        button.setSelected(notebookTab == tab);
        if (button.isSelected()) stylePrimaryButton(button);
        else styleChromeOutline(button);
    }

    private void renderNotebookChats(String notebookId, List<NotebookChats.Entry> chats,
                                     Map<String, HistoryStore.Issue> issuesById) {
        addNotebookPanelHeading(R.string.notebook_chats);
        if (issuesById == null) {
            notebookList.addView(bodyText(getString(R.string.notebook_not_measured)), touchParams());
            return;
        }
        List<NotebookTabs.ChatRow> rows = NotebookTabs.chatRows(chats, issuesById);
        if (rows.isEmpty()) {
            notebookList.addView(bodyText(getString(R.string.notebook_chats_empty)), touchParams());
        }
        for (NotebookTabs.ChatRow row : rows) {
            String question = notebookChatQuestion(row.question);
            String date = notebookChatDate(row.atMs);
            Button open = outlineButton(getString(R.string.notebook_chat_row, question, date));
            open.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
            open.setContentDescription(getString(R.string.history_open_description, question, date));
            open.setOnClickListener(view -> showBackIssue(issuesById.get(row.chatId)));
            notebookList.addView(open, touchParams());
            Button save = outlineButton(getString(R.string.notebook_chat_save));
            save.setContentDescription(getString(R.string.notebook_chat_save_description,
                    question, date));
            save.setOnClickListener(view -> saveNotebookChat(notebookId, row.chatId));
            notebookList.addView(save, touchParams());
            addNotebookRailRow(row.chatId, open);
        }
        int missing = NotebookTabs.missingChats(chats, issuesById);
        if (missing > 0) {
            notebookList.addView(bodyText(getResources().getQuantityString(
                    R.plurals.notebook_chats_missing, missing, missing)), touchParams());
        }
    }

    private void renderNotebookMemory(String notebookId, String memory) {
        addNotebookPanelHeading(R.string.notebook_memory);
        TextView body = bodyText("");
        if (memory == null) {
            body.setText(R.string.notebook_not_measured);
        } else if (memory.isEmpty()) {
            body.setText(R.string.notebook_memory_empty);
        } else {
            setMarkdownAnswer(body, memory);
        }
        notebookList.addView(body, touchParams());
        Button edit = outlineButton(getString(R.string.notebook_edit_memory));
        edit.setContentDescription(getString(R.string.notebook_edit_memory));
        edit.setEnabled(memory != null);
        edit.setOnClickListener(view -> {
            String current = NotebookTabs.readOrUnknown(() -> notebookMemory.read(notebookId));
            if (current != null) editNotebookMemory(new NotebookTabs.MemoryDraft(notebookId, current));
            else renderNotebookList();
        });
        notebookList.addView(edit, touchParams());
        List<NotebookCorrections.Entry> entries = NotebookCorrectionUi.read(notebookCorrections, notebookId);
        Button correct = outlineButton(getString(R.string.notebook_correct_memory));
        correct.setEnabled(NotebookCorrectionUi.enabled(memory, entries));
        correct.setOnClickListener(view -> correctNotebookMemory(
                new NotebookCorrectionUi.Draft(notebookId, "", "")));
        notebookList.addView(correct, touchParams());
        notebookList.addView(bodyText(getString(R.string.notebook_memory_limit,
                NotebookMemory.MAX_BYTES)), touchParams());
        addNotebookPanelHeading(R.string.notebook_corrections);
        if (entries == null || entries.isEmpty()) {
            notebookList.addView(bodyText(getString(entries == null
                    ? R.string.notebook_not_measured : R.string.notebook_corrections_empty)), touchParams());
            return;
        }
        Locale locale = getResources().getConfiguration().getLocales().get(0);
        for (NotebookCorrections.Entry entry : entries) {
            String label = NotebookCorrectionUi.rowLabel(entry, locale,
                    getResources().getQuantityString(R.plurals.notebook_correction_replacement, entry.count),
                    getResources().getQuantityString(R.plurals.notebook_correction_addition, entry.count));
            notebookList.addView(bodyText(label), touchParams());
        }
    }

    private void addNotebookPanelHeading(int title) {
        TextView heading = headingText(getString(title));
        heading.setAccessibilityHeading(true);
        notebookList.addView(heading, touchParams());
    }

    private void editNotebookMemory(NotebookTabs.MemoryDraft draft) {
        EditText editor = new EditText(this);
        editor.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        editor.setGravity(Gravity.TOP | Gravity.START);
        editor.setMinLines(4);
        editor.setMaxLines(8);
        editor.setMinimumHeight(dp(48));
        editor.setHint(R.string.notebook_memory);
        editor.setText(draft.markdown());
        typography.body(editor, typography.bodySp());
        AlertDialog dialog = showAlert(new AlertDialog.Builder(this)
                .setTitle(R.string.notebook_edit_memory)
                .setView(editor)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.notes_save, null));
        notebookMemoryEditorId = draft.notebookId();
        notebookMemoryEditor = editor;
        notebookMemoryDialog = dialog;
        dialog.setOnDismissListener(ignored -> {
            openAlerts.remove(dialog);
            if (notebookMemoryDialog == dialog) {
                notebookMemoryDialog = null;
                notebookMemoryEditor = null;
                notebookMemoryEditorId = null;
            }
        });
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setMinHeight(dp(48));
        Button save = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        save.setMinHeight(dp(48));
        save.setOnClickListener(view -> {
            NotebookTabs.MemoryDraft updated = new NotebookTabs.MemoryDraft(
                    draft.notebookId(), editor.getText().toString());
            if (!updated.save(notebookMemory)) {
                editor.setError(getString(R.string.notebook_not_measured));
                return;
            }
            dialog.dismiss();
            renderNotebookList();
        });
    }

    private void correctNotebookMemory(NotebookCorrectionUi.Draft draft) {
        if (correctionEditor != null && correctionEditor.dialog().isShowing()) return;
        EditText wrong = correctionField(R.string.notebook_correction_wrong, draft.wrong());
        EditText right = correctionField(R.string.notebook_correction_right, draft.right());
        LinearLayout fields = new LinearLayout(this);
        fields.setOrientation(LinearLayout.VERTICAL);
        fields.setPadding(dp(24), 0, dp(24), 0);
        fields.addView(wrong, touchParams());
        fields.addView(right, touchParams());
        TextView message = bodyText("");
        message.setVisibility(View.GONE);
        message.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        fields.addView(message, touchParams());
        TextWatcher clearErrors = new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                right.setError(null);
                message.setVisibility(View.GONE);
            }
            @Override public void afterTextChanged(Editable text) {}
        };
        wrong.addTextChangedListener(clearErrors);
        right.addTextChangedListener(clearErrors);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(fields);
        AlertDialog dialog = showAlert(new AlertDialog.Builder(this)
                .setTitle(R.string.notebook_correct_memory)
                .setView(scroll)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.notes_save, null));
        CorrectionEditor editor = new CorrectionEditor(dialog, draft.notebookId(), wrong, right);
        correctionEditor = editor;
        dialog.setOnDismissListener(ignored -> {
            openAlerts.remove(dialog);
            if (correctionEditor == editor) correctionEditor = null;
        });
        Button cancel = dialog.getButton(AlertDialog.BUTTON_NEGATIVE);
        Button save = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        for (Button button : new Button[] {cancel, save}) {
            button.setAllCaps(false);
            button.setMinWidth(dp(48));
            button.setMinHeight(dp(48));
            typography.body(button, typography.bodySp());
        }
        save.setOnClickListener(view -> {
            NotebookCorrectionUi.Draft updated = new NotebookCorrectionUi.Draft(
                    draft.notebookId(), wrong.getText().toString(), right.getText().toString());
            int error = switch (updated.save(notebookMemory, notebookCorrections, System.currentTimeMillis())) {
                case SAVED -> 0;
                case MISSING_RIGHT -> R.string.notebook_correction_missing_right;
                case SAME_WORDING -> R.string.notebook_correction_same_wording;
                case NOT_MEASURED -> R.string.notebook_not_measured;
            };
            if (error == R.string.notebook_not_measured) {
                right.setError(null);
                message.setVisibility(View.VISIBLE);
                message.setText(R.string.notebook_not_measured);
                return;
            }
            message.setVisibility(View.GONE);
            if (error != 0) {
                right.setError(getString(error));
                right.requestFocus();
                return;
            }
            dialog.dismiss();
            renderNotebookList();
        });
    }

    private EditText correctionField(int hint, String value) {
        EditText field = new EditText(this);
        field.setInputType(android.text.InputType.TYPE_CLASS_TEXT);
        field.setSingleLine(true);
        field.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        field.setFilters(new android.text.InputFilter[] {
                new android.text.InputFilter.LengthFilter(NotebookCorrections.MAX_TEXT_BYTES)
        });
        field.setMinimumHeight(dp(48));
        field.setHint(hint);
        field.setText(value);
        typography.body(field, typography.bodySp());
        return field;
    }

    private void renderNotebookNoteRows(List<NotebookStore.Note> allRows) {
        if (notebookList == null) return;
        boolean latestOnly = notesPageRoot != null && NotesPageLayout.latestOnly(panel);
        if (!NotebookTabs.showNotes(notebookTabRow != null, notesPageEditor, notebookTab)) {
            // Chats and Memory keep their own content, but the rail still follows the filter.
            refreshNotebookRailItems(allRows, latestOnly);
            updateNotebookRail();
            return;
        }
        notebookList.removeAllViews();
        notebookRailRowIds.clear();
        notebookRailRows.clear();
        notebookRailRowTops = new int[0];
        noteRows.clear();
        noteRowLabels.clear();
        String scope = TopicEntries.notebookScope(activeNotebookId);
        List<NotebookStore.Note> rows = TopicEntries.filterItems(
                topicChipRow, scope, allRows, note -> note.id, id -> true);
        if (allRows.isEmpty() && notesPageRoot != null) {
            notebookList.addView(bodyText(getString(R.string.notes_timeline_empty)), touchParams());
        } else if (rows.isEmpty() && notesPageRoot != null) {
            notebookList.addView(bodyText(getString(R.string.search_no_matches)), touchParams());
        }
        for (int index = 0; index < rows.size() && (!latestOnly || index == 0); index++) {
            NotebookStore.Note note = rows.get(index);
            LinearLayout row = new LinearLayout(this);
            row.setId(index == 0 ? R.id.notes_note_first : View.generateViewId());
            row.setOrientation(LinearLayout.VERTICAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(12), dp(8), dp(12), dp(8));
            row.setMinimumHeight(dp(72));
            row.setFocusable(true);
            row.setClickable(true);
            row.setContentDescription(getString(R.string.notes_open_note,
                    index + 1, noteRowLabel(note)));
            row.setAccessibilityDelegate(new View.AccessibilityDelegate() {
                @Override public void onInitializeAccessibilityNodeInfo(View host,
                        android.view.accessibility.AccessibilityNodeInfo info) {
                    super.onInitializeAccessibilityNodeInfo(host, info);
                    info.setClassName(Button.class.getName());
                    info.addAction(new android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction(
                            R.id.notes_undo_delete, getString(R.string.notes_menu_delete)));
                }

                @Override public boolean performAccessibilityAction(View host, int action,
                        android.os.Bundle args) {
                    if (action == R.id.notes_undo_delete) {
                        queueNoteDelete(note);
                        return true;
                    }
                    return super.performAccessibilityAction(host, action, args);
                }
            });
            TextView title = headingText(noteTitle(note));
            title.setSingleLine(true);
            title.setEllipsize(TextUtils.TruncateAt.END);
            row.addView(title);
            TextView preview = bodyText(notePreview(note));
            if (latestOnly) {
                setMarkdownText(preview, note.text, false);
                preview.setMaxLines(5);
            } else {
                preview.setSingleLine(true);
            }
            preview.setEllipsize(TextUtils.TruncateAt.END);
            row.addView(preview);
            TextView date = stateText(android.text.format.DateFormat
                    .getMediumDateFormat(this).format(new Date(note.createdAtMs)));
            typography.tabular(date);
            row.addView(date);
            row.setOnClickListener(view -> navigateNotes(() -> openNote(note)));
            float[] swipeStart = new float[2];
            row.setOnTouchListener((view, event) -> {
                if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                    swipeStart[0] = event.getRawX();
                    swipeStart[1] = event.getRawY();
                    return false;
                }
                if (event.getActionMasked() == MotionEvent.ACTION_UP
                        && NotesSwipePolicy.shouldDelete(swipeStart[0], event.getRawX(),
                                event.getRawY() - swipeStart[1],
                                Math.max(dp(NotesSwipePolicy.THRESHOLD_DP),
                                        row.getWidth() / 2f))) {
                    queueNoteDelete(note);
                    swipeStart[0] = -1f;
                    return true;
                }
                if (event.getActionMasked() == MotionEvent.ACTION_CANCEL) swipeStart[0] = -1f;
                return false;
            });
            noteRows.put(note.id, row);
            noteRowLabels.put(note.id, new TextView[]{title, preview});
            LinearLayout card = new LinearLayout(this);
            card.setGravity(Gravity.CENTER_VERTICAL);
            card.setBackground(panelDrawable(palette.stroke()));
            card.addView(row, new LinearLayout.LayoutParams(0, -2, 1f));
            if (notesPageRoot == null) {
                Button delete = outlineButton(getString(R.string.notes_row_delete));
                delete.setContentDescription(getString(R.string.notes_row_delete_description,
                        noteTitle(note)));
                delete.setOnClickListener(view -> queueNoteDelete(note));
                card.addView(delete, new LinearLayout.LayoutParams(-2, -2));
            } else {
                row.setOnLongClickListener(view -> {
                    showAlert(new AlertDialog.Builder(this).setTitle(noteTitle(note))
                            .setItems(new String[]{getString(R.string.notes_menu_delete)},
                                    (dialog, which) -> queueNoteDelete(note)));
                    return true;
                });
            }
            notebookList.addView(card, touchParams());
            if (notesPageRoot != null) addNotebookRailRow(note.id, card);
        }
        refreshNotebookRailItems(allRows, latestOnly);
        updateNotebookRail();
        if (notesPageRoot != null && typography.readerEnabled()) readerTextStyle.apply(notebookList);
    }

    private void setNoteTextFromStore(String text) {
        syncingNoteText = true;
        try {
            notes.setText(text);
            notes.setSelection(notes.length());
        } finally {
            syncingNoteText = false;
        }
    }

    private String noteRowLabel(NotebookStore.Note note) {
        return noteTitle(note) + ". " + notePreview(note);
    }

    private String noteTitle(NotebookStore.Note note) {
        if (!note.title.isEmpty()) return note.title;
        String text = note.text.replaceAll("(?m)^\\s{0,3}#{1,6}\\s+", "")
                .replaceAll("[*_~`]", "").trim();
        String title = text.split("\\R", 2)[0].trim();
        return title.isEmpty() ? getString(R.string.notes_empty_note) : title;
    }

    private String notePreview(NotebookStore.Note note) {
        String preview = note.text.replaceAll("(?m)^\\s{0,3}#{1,6}\\s+", "")
                .replaceAll("[*_~`]", "").replaceAll("(?m)^\\s*[-*+]\\s+", "")
                .replaceAll("(?m)^\\s*\\d+[.)]\\s+", "")
                .replaceAll("(?m)^\\s*>\\s?", "")
                .replaceAll("\\[([^]]*)]\\([^)]*\\)", "$1")
                .replaceAll("\\s+", " ").trim();
        if (preview.length() > 110) preview = preview.substring(0, 107) + "…";
        return preview;
    }

    private String timelineLabel(List<NotebookStore.Note> rows) {
        List<NotebookTimeline.Item> items = new ArrayList<>();
        for (NotebookStore.Note note : rows) {
            items.add(new NotebookTimeline.Item(NotebookTimeline.Kind.NOTE, note.id,
                    note.createdAtMs));
        }
        List<NotebookTimeline.Tick> ticks = NotebookTimeline.ticks(items,
                java.time.ZoneId.systemDefault(), dp(480), dp(48));
        notebookTimelineTicks.removeAllViews();
        for (NotebookTimeline.Tick tick : ticks) {
            Button date = outlineButton(timelineLabel(tick));
            date.setContentDescription(getString(R.string.notes_timeline_jump, tick.label));
            date.setMinHeight(dp(48));
            date.setOnClickListener(view -> {
                if (tick.index < 0 || tick.index >= rows.size()) return;
                NotebookStore.Note target = rows.get(tick.index);
                View row = noteRows.get(target.id);
                if (row != null) notebookRowsScroll.smoothScrollTo(0, ((View) row.getParent()).getTop());
            });
            notebookTimelineTicks.addView(date, touchParams());
        }
        String labels = getString(R.string.notes_timeline);
        if (!ticks.isEmpty()) {
            notebookTimeline.setTag(ticks);
        } else notebookTimeline.setTag(null);
        return labels;
    }

    @SuppressWarnings("unchecked")
    private void jumpTimeline() {
        List<NotebookTimeline.Tick> ticks = (List<NotebookTimeline.Tick>) notebookTimeline.getTag();
        if (ticks == null || ticks.isEmpty()) return;
        String[] labels = new String[ticks.size()];
        for (int i = 0; i < ticks.size(); i++) labels[i] = timelineLabel(ticks.get(i));
        showAlert(new AlertDialog.Builder(this).setTitle(R.string.notes_timeline)
                .setItems(labels, (dialog, which) -> {
                    int index = ticks.get(which).index;
                    List<NotebookStore.Note> rows = notebookStore.notes(activeNotebookId);
                    if (index >= 0 && index < rows.size()) openNote(rows.get(index));
                }));
    }

    private void showNoteMenu() {
        List<String> actions = new ArrayList<>();
        for (int label : new int[]{R.string.notes_menu_move, R.string.notes_menu_delete,
                R.string.notes_append_text, R.string.notes_add_tag, R.string.notes_link_note,
                R.string.notes_summarize, R.string.notes_save_chat}) {
            actions.add(getString(label));
        }
        if (coverMode) actions.add(getString(R.string.notes_read_preview));
        List<NotebookStore.Note> rows = notebookActionNotes(activeNotebookId);
        boolean savedNote = findActionNote(rows, activeNoteId) != null;
        int message = savedNote ? 0 : noteActionUnavailableMessage(rows);
        showNoteChoices(R.string.notes_editor_menu_title, actions, message,
                which -> savedNote || which < 2 || which > 4,
                which -> {
            switch (which) {
                case 0 -> moveNoteToNotebook();
                case 1 -> {
                    NotebookStore.Note note = activeNote();
                    if (note != null) queueNoteDelete(note);
                    activeNoteId = "";
                    leaveNoteEditor();
                }
                case 2 -> editNoteAction(new NoteActions.EditDraft(NoteActions.Edit.APPEND, activeNoteId, ""));
                case 3 -> editNoteAction(new NoteActions.EditDraft(NoteActions.Edit.TAG, activeNoteId, ""));
                case 4 -> linkNotebookNote();
                case 5 -> summarizeNotebookNotes();
                case 6 -> chooseNotebookChat();
                case 7 -> showNoteReadPreview();
            }
        });
    }

    private AlertDialog showNoteActionDialog(AlertDialog.Builder builder) {
        if (noteActionDialog != null) noteActionDialog.dismiss();
        noteActionDraft = null;
        noteActionInput = null;
        AlertDialog dialog = showAlert(builder);
        noteActionDialog = dialog;
        dialog.setOnDismissListener(ignored -> {
            openAlerts.remove(dialog);
            if (noteActionDialog == dialog) {
                noteActionDialog = null;
                noteActionDraft = null;
                noteActionInput = null;
            }
        });
        for (int which : new int[]{AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE}) {
            Button button = dialog.getButton(which);
            if (button != null) {
                button.setMinHeight(dp(48));
                button.setMinWidth(dp(48));
            }
        }
        return dialog;
    }

    private void showNoteChoices(int title, List<String> labels, java.util.function.IntConsumer pick) {
        showNoteChoices(title, labels, 0, index -> true, pick);
    }

    private void showNoteChoices(int title, List<String> labels, int message,
                                 java.util.function.IntPredicate enabled,
                                 java.util.function.IntConsumer pick) {
        android.widget.ListView choices = new android.widget.ListView(this);
        if (message != 0) {
            TextView explanation = bodyText(getString(message));
            explanation.setPadding(dp(16), dp(8), dp(16), dp(8));
            choices.addHeaderView(explanation, null, false);
        }
        choices.setAdapter(new android.widget.ArrayAdapter<String>(this,
                android.R.layout.simple_list_item_1, labels) {
            @Override public boolean areAllItemsEnabled() { return false; }

            @Override public boolean isEnabled(int position) { return enabled.test(position); }

            @Override public View getView(int position, View convertView, ViewGroup parent) {
                TextView row = convertView instanceof TextView ? (TextView) convertView : bodyText("");
                row.setText(getItem(position));
                row.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
                row.setPadding(dp(16), dp(8), dp(16), dp(8));
                row.setMinHeight(dp(48));
                row.setEnabled(isEnabled(position));
                row.setAlpha(row.isEnabled() ? 1f : 0.65f);
                return row;
            }
        });
        AlertDialog dialog = showNoteActionDialog(new AlertDialog.Builder(this).setTitle(title)
                .setView(choices).setNegativeButton(R.string.cancel, null));
        choices.setOnItemClickListener((parent, view, position, id) -> {
            dialog.dismiss();
            pick.accept(position - choices.getHeaderViewsCount());
        });
    }

    private List<NotebookStore.Note> notebookActionNotes(String notebookId) {
        List<NotebookStore.Note> rows = notebookStore == null || notebookId == null ? null
                : NotebookTabs.readOrUnknown(() -> notebookStore.measuredNotes(notebookId));
        return rows == null ? null : NotesListRows.visible(rows, noteUndoQueue.value());
    }

    private void noteActionMessage(int message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    private int noteActionUnavailableMessage(List<NotebookStore.Note> rows) {
        return rows == null ? R.string.notebook_not_measured : R.string.notes_actions_save_first;
    }

    private NotebookStore.Note findActionNote(List<NotebookStore.Note> rows, String noteId) {
        if (rows != null) {
            for (NotebookStore.Note row : rows) {
                if (row.id.equals(noteId)) return row;
            }
        }
        return null;
    }

    private void upsertNoteAction(NotebookStore.Note note) {
        notebookStore.upsert(note);
        refreshNoteActionRow(note);
    }

    private void refreshNoteActionRow(NotebookStore.Note note) {
        noteCache.put(note.id, note);
        updateNoteRow(note);
    }

    private void editNoteAction(NoteActions.EditDraft draft) {
        String notebookId = activeNotebookId;
        List<NotebookStore.Note> rows = notebookActionNotes(notebookId);
        if (findActionNote(rows, draft.noteId()) == null) {
            noteActionMessage(noteActionUnavailableMessage(rows));
            return;
        }
        boolean multiline = draft.action() == NoteActions.Edit.APPEND;
        int title = multiline ? R.string.notes_append_text : R.string.notes_add_tag;
        EditText input = new EditText(this);
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | (multiline ? android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE : 0));
        input.setSingleLine(!multiline);
        input.setFilters(new android.text.InputFilter[]{
                new android.text.InputFilter.LengthFilter(NotebookStore.MAX_TEXT_BYTES)});
        input.setText(draft.text());
        input.setSelection(input.length());
        if (multiline) {
            input.setGravity(Gravity.TOP | Gravity.START);
            input.setMinLines(3);
            input.setMaxLines(6);
        }
        input.setMinimumHeight(dp(48));
        input.setId(View.generateViewId());
        typography.body(input, typography.bodySp());
        TextView label = bodyText(getString(multiline ? R.string.notes_text_to_append
                : R.string.notes_tag_label));
        label.setLabelFor(input.getId());
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(16), dp(8), dp(16), dp(8));
        form.addView(label, touchParams());
        form.addView(input, touchParams());
        AlertDialog dialog = showNoteActionDialog(new AlertDialog.Builder(this).setTitle(title)
                .setView(form).setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.notes_save, null));
        noteActionDraft = draft;
        noteActionInput = input;
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            String value = input.getText().toString();
            if (value.trim().isEmpty()) {
                dialog.dismiss();
                return;
            }
            try {
                List<NotebookStore.Note> current = notebookActionNotes(notebookId);
                NotebookStore.Note note = findActionNote(current, draft.noteId());
                if (note == null) {
                    input.setError(getString(noteActionUnavailableMessage(current)));
                    return;
                }
                boolean editing = notesPageEditor && note.id.equals(activeNoteId);
                NotebookStore.Note updated = multiline
                        ? NoteActions.append(note, editing ? noteTitleInput.getText().toString() : note.title,
                                editing ? notes.getText().toString() : note.text, value)
                        : NoteActions.tag(note, value);
                if (updated != note) {
                    upsertNoteAction(updated);
                    if (multiline && note.id.equals(activeNoteId)) {
                        noteTextRevision++;
                        clearNoteEditorError();
                        if (editing) noteTitleInput.setText(updated.title);
                        setNoteTextFromStore(updated.text);
                    }
                }
                dialog.dismiss();
                if (!multiline) noteActionMessage(updated == note
                        ? R.string.notes_tag_exists : R.string.notes_tag_added);
            } catch (IllegalArgumentException | ClassCastException failure) {
                input.setError(getString(R.string.notes_editor_save_failed));
            }
        });
    }

    private void linkNotebookNote() {
        String notebookId = activeNotebookId;
        String noteId = activeNoteId;
        List<NotebookStore.Note> rows = notebookActionNotes(notebookId);
        if (rows == null) {
            noteActionMessage(R.string.notebook_not_measured);
            return;
        }
        if (findActionNote(rows, noteId) == null) {
            noteActionMessage(R.string.notes_actions_save_first);
            return;
        }
        List<String> otherIds = new ArrayList<>();
        List<String> titles = new ArrayList<>();
        for (NotebookStore.Note note : rows) {
            if (note.id.equals(noteId)) continue;
            otherIds.add(note.id);
            titles.add(getString(R.string.notes_link_choice, otherIds.size(), noteTitle(note),
                    issueDate(note.createdAtMs)));
        }
        if (otherIds.isEmpty()) {
            noteActionMessage(R.string.notes_link_empty);
            return;
        }
        showNoteChoices(R.string.notes_link_note, titles, which -> {
            try {
                List<NotebookStore.Note> current = notebookActionNotes(notebookId);
                NotebookStore.Note note = findActionNote(current, noteId);
                NotebookStore.Note other = findActionNote(current, otherIds.get(which));
                if (note == null || other == null) {
                    noteActionMessage(R.string.notes_link_unavailable);
                    return;
                }
                List<NotebookStore.Note> linked = NoteActions.link(note, other);
                if (linked.get(0) != note || linked.get(1) != other) {
                    notebookStore.upsertNotes(linked);
                    linked.forEach(this::refreshNoteActionRow);
                    Toast.makeText(this, getString(R.string.notes_link_added, noteTitle(other)),
                            Toast.LENGTH_SHORT).show();
                } else {
                    Toast.makeText(this, getString(R.string.notes_link_exists, noteTitle(other)),
                            Toast.LENGTH_SHORT).show();
                }
            } catch (IllegalArgumentException | ClassCastException failure) {
                noteActionMessage(R.string.notes_editor_save_failed);
            }
        });
    }

    private void summarizeNotebookNotes() {
        List<NotebookStore.Note> rows = notebookActionNotes(activeNotebookId);
        if (rows == null) {
            noteActionMessage(R.string.notebook_not_measured);
            return;
        }
        List<NotebookStore.Note> oldestFirst = new ArrayList<>(rows);
        java.util.Collections.reverse(oldestFirst);
        String question = NoteActions.summaryQuestion(oldestFirst,
                getString(R.string.notes_summary_prompt));
        if (question.isEmpty()) {
            noteActionMessage(R.string.notes_summary_empty);
            return;
        }
        TextView heading = headingText(getString(R.string.notes_summary_question));
        heading.setAccessibilityHeading(true);
        TextView body = bodyText(question);
        body.setTextIsSelectable(true);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(16), dp(8), dp(16), dp(8));
        content.addView(heading, touchParams());
        content.addView(bodyText(getString(R.string.notes_summary_scope)), touchParams());
        content.addView(body, touchParams());
        content.addView(bodyText(getString(R.string.notes_summary_status,
                getString(R.string.notebook_not_measured))), touchParams());
        ScrollView scroll = new ScrollView(this);
        scroll.addView(content);
        showNoteActionDialog(new AlertDialog.Builder(this).setTitle(R.string.notes_summarize)
                .setView(scroll).setPositiveButton(R.string.close, null));
    }

    private void chooseNotebookChat() {
        String notebookId = activeNotebookId;
        List<NotebookChats.Entry> chats = notebookChats == null ? null : NotebookTabs.readOrUnknown(
                () -> notebookChats.measuredChats(notebookId));
        Map<String, HistoryStore.Issue> history = NotebookTabs.chatHistory(historyStore);
        if (chats == null || history == null) {
            noteActionMessage(R.string.notebook_not_measured);
            return;
        }
        List<NotebookTabs.ChatRow> rows = NotebookTabs.chatRows(chats, history);
        if (rows.isEmpty()) {
            noteActionMessage(chats.isEmpty() ? R.string.notebook_chats_empty
                    : R.string.notebook_not_measured);
            return;
        }
        List<String> labels = new ArrayList<>();
        for (NotebookTabs.ChatRow row : rows) {
            labels.add(getString(R.string.notebook_chat_row,
                    notebookChatQuestion(row.question), notebookChatDate(row.atMs)));
        }
        showNoteChoices(R.string.notes_save_chat, labels,
                which -> saveNotebookChat(notebookId, rows.get(which).chatId));
    }

    private String notebookChatQuestion(String value) {
        return value.isEmpty() ? getString(R.string.notebook_chat_no_question) : value;
    }

    private String notebookChatDate(long atMs) {
        return atMs > 0 ? issueDate(atMs) : getString(R.string.notebook_not_measured);
    }

    private void saveNotebookChat(String notebookId, String chatId) {
        if (notebookStore == null) {
            noteActionMessage(R.string.notebook_not_measured);
            return;
        }
        confirmNoteNavigation(() -> {
            try {
                Map<String, HistoryStore.Issue> history = NotebookTabs.chatHistory(historyStore);
                HistoryStore.Issue issue = history == null ? null : history.get(chatId);
                if (issue == null) {
                    noteActionMessage(R.string.notebook_not_measured);
                    return;
                }
                NotebookTabs.ChatNoteFields fields = NotebookTabs.chatNoteFields(issue);
                NotebookStore.Note note = NoteActions.saveChat(nextNoteId(), notebookId, issue.id,
                        fields.model(), fields.question(), fields.answer(), fields.timestamp());
                upsertNoteAction(note);
                openNote(note);
            } catch (IllegalArgumentException failure) {
                noteActionMessage(R.string.notes_editor_save_failed);
            } catch (ClassCastException unreadable) {
                noteActionMessage(R.string.notebook_not_measured);
            }
        });
    }

    private void showNoteReadPreview() {
        TextView body = bodyText("");
        body.setPadding(dp(16), dp(8), dp(16), dp(8));
        setMarkdownText(body, notes.getText().toString(), false);
        body.setTextIsSelectable(true);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(body);
        showNoteActionDialog(new AlertDialog.Builder(this).setTitle(R.string.notes_read_preview)
                .setView(scroll).setPositiveButton(android.R.string.ok, null));
    }

    private void navigateNotes(Runnable destination) {
        confirmNoteNavigation(() -> {
            if (notesPageEditor) leaveNoteEditor();
            destination.run();
        });
    }

    private void confirmNoteNavigation(Runnable destination) {
        if (!notesPageEditor) {
            destination.run();
            return;
        }
        NotebookStore.Note prior;
        try {
            prior = activeNote();
        } catch (ClassCastException unreadable) {
            noteActionMessage(R.string.notebook_not_measured);
            return;
        }
        String title = noteTitleInput.getText().toString();
        String body = notes.getText().toString();
        if ((prior == null ? "" : prior.title).equals(title)
                && (prior == null ? "" : prior.text).equals(body)) {
            destination.run();
            return;
        }
        showNoteActionDialog(new AlertDialog.Builder(this).setMessage(R.string.notes_discard_changes)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.rewrite_discard, (dialog, which) -> destination.run()));
    }

    private NotebookStore.Note activeNote() {
        if (notebookStore == null || activeNoteId == null) return null;
        for (NotebookStore.Note note : notebookStore.notes(activeNotebookId))
            if (note.id.equals(activeNoteId)) return note;
        return null;
    }

    private void moveNoteToNotebook() {
        NotebookStore.Note note = activeNote();
        List<NotebookStore.Notebook> books = notebookStore.notebooks();
        if (note == null || books.size() < 2) return;
        String[] choices = new String[books.size()];
        for (int i = 0; i < books.size(); i++) choices[i] = books.get(i).title;
        showNoteActionDialog(new AlertDialog.Builder(this).setTitle(R.string.notes_move_notebook_title)
                .setItems(choices, (dialog, which) -> {
                    NotebookStore.Notebook target = books.get(which);
                    if (target.id.equals(activeNotebookId)) return;
                    saveEditedNote(target.id);
                }));
    }

    private void showRewriteChoices() {
        if (notes == null || notes.length() == 0) return;
        rewriteReturnFocus = getCurrentFocus();
        InputMethodManager keyboard = getSystemService(InputMethodManager.class);
        if (keyboard != null) keyboard.hideSoftInputFromWindow(notes.getWindowToken(), 0);
        rewriteSource = notes.getText().toString();
        rewriteNoteId = activeNoteId;
        rewriteNotebookId = activeNotebookId;
        rewriteSourceRevision = noteTextRevision;
        rewritePanelSource = rewriteSource;
        rewritePanelNoteId = activeNoteId;
        rewritePanelNotebookId = activeNotebookId;
        rewritePanelSourceRevision = noteTextRevision;
        rewriteResult = "";
        rewriteMode = RewriteRequest.Mode.TIDY;
        rewriteShape = RewriteRequest.Shape.PROSE;
        renderRewritePanel(false);
    }

    private void renderRewritePanel(boolean previewReady) {
        if (notesPageRoot == null) return;
        rewritePreviewReady = previewReady;
        if (rewritePanel != null) detach(rewritePanel);
        rewritePanel = new FrameLayout(this);
        rewritePanel.setBackground(panelDrawable(palette.stroke()));
        rewritePanel.setClickable(true);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(16), dp(12), dp(16), dp(12));
        TextView heading = headingText(getString(R.string.rewrite_title));
        content.addView(heading);
        Button tidy = outlineButton(getString(R.string.rewrite_tidy_prose));
        tidy.setId(R.id.notes_rewrite_tidy);
        tidy.setOnClickListener(view -> runRewritePreset(
                RewriteRequest.Mode.TIDY, RewriteRequest.Shape.PROSE));
        if (!previewReady && panelRewrite == null) content.addView(tidy, touchParams());
        Button shorten = outlineButton(getString(R.string.rewrite_shorten_bullets));
        shorten.setId(R.id.notes_rewrite_shorten);
        shorten.setOnClickListener(view -> runRewritePreset(
                RewriteRequest.Mode.SHORTEN, RewriteRequest.Shape.STRUCTURED));
        if (!previewReady && panelRewrite == null) content.addView(shorten, touchParams());
        rewriteProgressLine = bodyText("");
        rewriteProgressLine.setId(R.id.notes_rewrite_error);
        content.addView(rewriteProgressLine);
        if (previewReady) {
            content.addView(headingText(getString(R.string.rewrite_preview_title)));
            LinearLayout comparison = new LinearLayout(this);
            boolean columns = NotesPageLayout.split(panel, formFactor.layout) || (rewritePanelWidthDp() >= 400
                    && getResources().getConfiguration().fontScale <= 1.2f);
            comparison.setOrientation(columns ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
            addRewriteComparison(comparison, R.string.rewrite_before_label, rewriteSource, false, columns);
            addRewriteComparison(comparison, R.string.rewrite_after_label, rewriteResult, true, columns);
            content.addView(comparison);
        }
        rewriteActions = new LinearLayout(this);
        Button discard = outlineButton(getString(R.string.rewrite_discard));
        discard.setId(R.id.notes_rewrite_discard);
        discard.setOnClickListener(view -> closeRewritePanel());
        rewriteActions.addView(discard, weightedTouchParams());
        if (previewReady) {
            Button accept = outlineButton(getString(R.string.rewrite_accept));
            accept.setId(R.id.notes_rewrite_accept);
            accept.setContentDescription(getString(R.string.rewrite_replace_description));
            stylePrimaryButton(accept);
            accept.setOnClickListener(view -> applyRewriteResult());
            rewriteActions.addView(accept, weightedTouchParams());
        }
        ScrollView scroll = new ScrollView(this);
        scroll.addView(content);
        LinearLayout sheet = new LinearLayout(this);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setPadding(dp(Space.S), dp(Space.S), dp(Space.S), dp(Space.S));
        sheet.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));
        sheet.addView(rewriteActions, new LinearLayout.LayoutParams(-1, -2));
        rewritePanel.addView(sheet, new FrameLayout.LayoutParams(-1, -1));
        rewritePanel.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        rewritePanel.setFocusable(true);
        rewritePanel.setAccessibilityPaneTitle(getString(R.string.rewrite_title));
        notesPageRoot.addView(rewritePanel, new FrameLayout.LayoutParams(-1, -1));
        notesPageRoot.getChildAt(0).setImportantForAccessibility(
                View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        rewritePanel.post(() -> {
            if (rewritePanel == null) return;
            heading.setFocusable(true);
            heading.requestFocus();
            heading.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null);
        });
        if (previewReady) rewriteProgressLine.setVisibility(View.GONE);
    }

    private float rewritePanelWidthDp() {
        return notesPageRoot.getWidth() / getResources().getDisplayMetrics().density;
    }

    private void addRewriteComparison(LinearLayout parent, int label, String text,
                                      boolean result, boolean columns) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(8), dp(8), dp(8), dp(8));
        card.setBackground(panelDrawable(palette.stroke()));
        card.addView(labelText(getString(label)));
        TextView body = bodyText("");
        setMarkdownText(body, text, false);
        if (result) {
            body.setId(R.id.notes_rewrite_preview);
            body.setTextIsSelectable(true);
        }
        card.addView(body);
        LinearLayout.LayoutParams params = columns
                ? new LinearLayout.LayoutParams(0, -2, 1f) : new LinearLayout.LayoutParams(-1, -2);
        if (result && columns) params.leftMargin = dp(8);
        if (result && !columns) params.topMargin = dp(8);
        parent.addView(card, params);
    }

    private void runRewritePreset(RewriteRequest.Mode mode, RewriteRequest.Shape shape) {
        if (panelRewrite != null || (rewriteFuture != null && !rewriteFuture.isDone())) return;
        rewriteMode = mode;
        rewriteShape = shape;
        rewriteResult = "";
        panelRewrite = new PanelRewrite(rewriteSource, mode, shape);
        renderRewritePanel(false);
        rewriteNetwork.execute(panelRewrite.result);
        showRunningRewrite();
    }

    private void showRunningRewrite() {
        rewriteProgressLine.setText(R.string.rewrite_running_detail);
        LinearLayout actions = rewriteActions;
        Button cancel = outlineButton(getString(R.string.stop));
        cancel.setId(R.id.notes_rewrite_cancel);
        cancel.setOnClickListener(view -> {
            cancelPanelRewrite();
            renderRewritePanel(false);
            offerRewriteRetry(R.string.rewrite_cancelled);
        });
        actions.removeAllViews();
        actions.addView(cancel, weightedTouchParams());
        finishPanelRewrite();
    }

    private void finishPanelRewrite() {
        handler.removeCallbacks(checkPanelRewrite);
        PanelRewrite work = panelRewrite;
        if (!visible || work == null || rewritePanel == null) return;
        if (!work.result.isDone()) {
            handler.postDelayed(checkPanelRewrite, 100);
            return;
        }
        panelRewrite = null;
        try {
            rewriteResult = work.result.get();
            renderRewritePanel(true);
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            renderRewritePanel(false);
            offerRewriteRetry(R.string.rewrite_unavailable);
        } catch (ExecutionException failure) {
            renderRewritePanel(false);
            Throwable reason = failure.getCause();
            int message = R.string.rewrite_unavailable;
            if (reason instanceof RewriteModel.IncompleteReply) message = R.string.rewrite_incomplete;
            if (reason instanceof RewriteModel.MissingBullets) message = R.string.rewrite_missing_bullets;
            offerRewriteRetry(message);
        }
    }

    private void offerRewriteRetry(int message) {
        rewriteProgressLine.setText(message);
        Button retryRewrite = outlineButton(getString(R.string.lane_retry));
        styleErrorButton(retryRewrite, message != R.string.rewrite_cancelled);
        retryRewrite.setOnClickListener(view -> runRewritePreset(rewriteMode, rewriteShape));
        rewriteActions.addView(retryRewrite, 0, weightedTouchParams());
    }

    private void cancelPanelRewrite() {
        handler.removeCallbacks(checkPanelRewrite);
        if (panelRewrite == null) return;
        panelRewrite.cancel();
        panelRewrite = null;
    }

    private static final class PanelRewrite {
        final AtomicReference<HttpURLConnection> connection = new AtomicReference<>();
        final FutureTask<String> result;

        PanelRewrite(String source, RewriteRequest.Mode mode, RewriteRequest.Shape shape) {
            result = new FutureTask<>(() -> {
                long started = SystemClock.elapsedRealtime();
                return RewriteModel.rewrite(source, mode, shape, request -> {
                    if (Thread.currentThread().isInterrupted()
                            || SystemClock.elapsedRealtime() - started > 180_000) {
                        throw new IOException("Rewrite timed out");
                    }
                    return RewriteModel.parseReply(postRewriteRequest(request, connection));
                });
            });
        }

        void cancel() {
            result.cancel(true);
            HttpURLConnection active = connection.getAndSet(null);
            if (active != null) active.disconnect();
        }
    }

    private void applyRewriteResult() {
        if (!rewriteTargetIsCurrent(rewritePanelNoteId, rewritePanelNotebookId,
                rewritePanelSource, rewritePanelSourceRevision)) {
            showRewriteConflict();
            return;
        }
        String prior = notes.getText().toString();
        RewriteUndo undo = new RewriteUndo(prior);
        notes.setText(rewriteResult);
        notes.setSelection(notes.length());
        if (!notesPageEditor) saveActiveNote(rewriteResult, true);
        closeRewritePanel();
        bindRewriteUndo(new AppliedRewrite(activeNotebookId, activeNoteId, undo,
                SystemClock.elapsedRealtime() + NoteUndoQueue.WINDOW_MS));
    }

    private void bindRewriteUndo(AppliedRewrite applied) {
        if (applied == null || noteUndoBar == null || noteUndoQueue.pending()) return;
        long remaining = applied.expiresAt() - SystemClock.elapsedRealtime();
        if (remaining <= 0) return;
        appliedRewrite = applied;
        noteUndoBar.setText(getString(R.string.rewrite_applied_undo));
        noteUndoBar.setContentDescription(getString(R.string.rewrite_undo_description));
        noteUndoBar.setVisibility(View.VISIBLE);
        noteUndoBar.setOnClickListener(view -> {
            if (appliedRewrite != applied || !applied.notebookId().equals(activeNotebookId)
                    || !applied.noteId().equals(activeNoteId)) return;
            String prior = applied.undo().restore();
            notes.setText(prior);
            notes.setSelection(notes.length());
            if (!notesPageEditor) saveActiveNote(prior, true);
            handler.removeCallbacks(hideRewriteUndo);
            hideRewriteUndo.run();
        });
        handler.removeCallbacks(hideRewriteUndo);
        handler.postDelayed(hideRewriteUndo, remaining);
    }

    private void closeRewritePanel() {
        cancelPanelRewrite();
        if (rewriteFuture != null && !rewriteFuture.isDone()) cancelRewrite();
        if (rewritePanel != null) detach(rewritePanel);
        rewritePanel = null;
        rewriteActions = null;
        if (notesPageRoot != null) notesPageRoot.getChildAt(0).setImportantForAccessibility(
                View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
        if (rewriteReturnFocus != null && rewriteReturnFocus.getVisibility() == View.VISIBLE) {
            rewriteReturnFocus.requestFocus();
            rewriteReturnFocus.performAccessibilityAction(
                    AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null);
        }
        rewriteReturnFocus = null;
    }

    private RadioButton rewriteChoice(int id, int label) {
        RadioButton button = new RadioButton(this);
        button.setId(id);
        button.setText(label);
        button.setTextColor(themeColor(R.color.newspaper_ink));
        button.setMinHeight(dp(CoverScreenPolicy.MIN_ACTION_ROW_DP));
        return button;
    }

    private void startRewrite(String source, RewriteRequest.Mode mode, RewriteRequest.Shape shape,
                              AlertDialog choices, TextView errorLine) {
        errorLine.setVisibility(View.GONE);
        if (rewriteFuture != null && !rewriteFuture.isDone()) return;
        rewriteCancelled.set(false);
        AlertDialog progress = new AlertDialog.Builder(this, R.style.LinkDialogTheme)
                .setTitle(R.string.rewrite_running)
                .setMessage(R.string.rewrite_running_detail)
                .setNegativeButton(R.string.rewrite_cancel, (dialog, which) -> cancelRewrite())
                .setOnCancelListener(dialog -> cancelRewrite())
                .create();
        rewriteProgress = progress;
        progress.setCanceledOnTouchOutside(false);
        progress.setOnDismissListener(ignored -> openAlerts.remove(progress));
        openAlerts.add(progress);
        progress.show();
        progress.getButton(AlertDialog.BUTTON_NEGATIVE).setId(R.id.notes_rewrite_cancel);
        applyPaletteToAlert(progress);
        // One dialog at a time: the choices return for an error or a cancel, and close on success.
        choices.hide();
        rewriteFuture = rewriteNetwork.submit(() -> {
            long started = SystemClock.elapsedRealtime();
            try {
                String result = RewriteModel.rewrite(source, mode, shape, request -> {
                    if (Thread.currentThread().isInterrupted()
                            || SystemClock.elapsedRealtime() - started > 180_000) {
                        throw new IOException("Rewrite timed out");
                    }
                    String reply = postRewriteRequest(request, rewriteConnection);
                    return RewriteModel.parseReply(reply);
                });
                runOnUiThread(() -> {
                    if (isFinishing()) return;
                    progress.dismiss();
                    if (rewriteCancelled.get()) {
                        choices.show();
                        return;
                    }
                    choices.dismiss();
                    showRewritePreview(source, result, rewriteNoteId, rewriteNotebookId,
                            rewriteSourceRevision);
                });
            } catch (IOException | RuntimeException failure) {
                runOnUiThread(() -> {
                    progress.dismiss();
                    if (isFinishing()) return;
                    choices.show();
                    if (rewriteCancelled.get()) return;
                    errorLine.setText(R.string.rewrite_unavailable);
                    errorLine.setVisibility(View.VISIBLE);
                });
            }
        });
    }

    private static String postRewriteRequest(String body,
            AtomicReference<HttpURLConnection> rewriteConnection) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(RewriteModel.ENDPOINT).openConnection();
        rewriteConnection.set(connection);
        try {
            if (Thread.currentThread().isInterrupted()) throw new IOException("Rewrite cancelled");
            connection.setRequestMethod("POST");
            connection.setConnectTimeout(3000);
            connection.setReadTimeout(60_000);
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            connection.setFixedLengthStreamingMode(bytes.length);
            try (java.io.OutputStream output = connection.getOutputStream()) {
                output.write(bytes);
            }
            int statusCode = connection.getResponseCode();
            InputStream stream = statusCode >= 200 && statusCode < 300
                    ? connection.getInputStream() : connection.getErrorStream();
            String response = readRewriteBody(stream);
            if (statusCode < 200 || statusCode >= 300) throw new IOException("Rewrite server unavailable");
            return response;
        } finally {
            rewriteConnection.compareAndSet(connection, null);
            connection.disconnect();
        }
    }

    private static String readRewriteBody(InputStream input) throws IOException {
        if (input == null) throw new IOException("Empty model reply");
        try (InputStream stream = input; ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            int total = 0;
            int read;
            while ((read = stream.read(buffer)) != -1) {
                total += read;
                if (total > 1_048_576) throw new IOException("Model reply is too large");
                output.write(buffer, 0, read);
            }
            return new String(output.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private void cancelRewrite() {
        rewriteCancelled.set(true);
        HttpURLConnection connection = rewriteConnection.getAndSet(null);
        if (connection != null) connection.disconnect();
        if (rewriteFuture != null) rewriteFuture.cancel(true);
        rewriteFuture = null;
    }

    private void showRewritePreview(String source, String preview, String sourceNoteId,
                                    String sourceNotebookId, long sourceRevision) {
        TextView result = bodyText(preview);
        result.setId(R.id.notes_rewrite_preview);
        result.setTextIsSelectable(true);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.addView(result);
        AlertDialog dialog = new AlertDialog.Builder(this, R.style.LinkDialogTheme)
                .setTitle(R.string.rewrite_preview_title)
                .setView(scroll)
                .setNegativeButton(R.string.rewrite_discard, (ignored, which) ->
                        RewritePreview.apply(source, preview, false, accepted -> { }))
                .setPositiveButton(R.string.rewrite_accept, (ignored, which) -> {
                    if (!rewriteTargetIsCurrent(sourceNoteId, sourceNotebookId, source,
                            sourceRevision)) {
                        showRewriteConflict();
                        return;
                    }
                    RewritePreview.apply(source, preview, true, accepted -> {
                        notes.setText(accepted);
                        notes.setSelection(notes.length());
                        saveActiveNote(accepted, true);
                    });
                })
                .create();
        dialog.setOnDismissListener(ignored -> openAlerts.remove(dialog));
        openAlerts.add(dialog);
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setId(R.id.notes_rewrite_accept);
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setId(R.id.notes_rewrite_discard);
        applyPaletteToAlert(dialog);
    }

    private boolean rewriteTargetIsCurrent() {
        return rewriteTargetIsCurrent(rewriteNoteId, rewriteNotebookId, rewriteSource,
                rewriteSourceRevision);
    }

    private boolean rewriteTargetIsCurrent(String sourceNoteId, String sourceNotebookId,
                                           String source, long sourceRevision) {
        return RewritePreview.canAccept(sourceNoteId, sourceNotebookId, source,
                sourceRevision, activeNoteId, activeNotebookId,
                notes == null ? null : notes.getText().toString(), noteTextRevision);
    }

    private void showRewriteConflict() {
        showAlert(new AlertDialog.Builder(this)
                .setMessage(R.string.rewrite_source_changed)
                .setPositiveButton(android.R.string.ok, null));
    }

    private void chooseNotebook() {
        flushPendingNoteSave();
        NotebookStore store = notebookStore;
        List<NotebookStore.Notebook> books = store.notebooks();
        books.sort((left, right) -> left.title.compareToIgnoreCase(right.title));
        NotebookStore.Notebook currentBook = null;
        for (NotebookStore.Notebook book : books) {
            if (book.id.equals(activeNotebookId)) {
                currentBook = book;
                break;
            }
        }
        NotebookStore.Notebook active = currentBook;
        String pendingDeleteId = noteUndoQueue.value() == null ? "" : noteUndoQueue.value().id;
        String emptyNoteLabel = getString(R.string.notes_empty_note);
        AtomicReference<List<TurnSearch.NoteDocument>> fallbackDocs = new AtomicReference<>();
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(16), dp(8), dp(16), dp(8));
        content.setFocusableInTouchMode(true);
        EditText search = new EditText(this);
        search.setInputType(EditorInfo.TYPE_CLASS_TEXT);
        search.setSingleLine(true);
        search.setMinHeight(dp(48));
        search.setMinimumHeight(dp(48));
        search.setHint(R.string.notes_search_notebooks);
        search.setHintTextColor(themeColor(R.color.you_asked_label));
        search.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        search.setOnEditorActionListener((view, actionId, event) -> {
            if (actionId != EditorInfo.IME_ACTION_SEARCH) return false;
            InputMethodManager keyboard = getSystemService(InputMethodManager.class);
            if (keyboard != null) keyboard.hideSoftInputFromWindow(view.getWindowToken(), 0);
            return true;
        });
        typography.body(search, typography.bodySp());
        content.addView(search, touchParams());
        LinearLayout rows = new LinearLayout(this);
        rows.setOrientation(LinearLayout.VERTICAL);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(rows);
        content.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));
        AlertDialog.Builder builder = new AlertDialog.Builder(this, R.style.LinkDialogTheme)
                .setTitle(R.string.notes_directory_title)
                .setView(content)
                .setNegativeButton(R.string.cancel, null);
        if (!coverMode) {
            builder.setNeutralButton(R.string.notes_new_notebook, (ignored, which) -> createNotebook())
                    .setPositiveButton(R.string.notes_manage_notebook, (ignored, which) -> manageNotebook());
        }
        AlertDialog dialog = showAlert(builder, notebookSearch::cancel);
        Runnable renderDefault = () -> {
            rows.removeAllViews();
            boolean hasResults = false;
            if (active != null) {
                rows.addView(labelText(getString(R.string.notes_current_notebook)));
                addNotebookDirectoryRow(rows, active, dialog, null);
                hasResults = true;
            }
            if (books.size() > 1) {
                rows.addView(labelText(getString(R.string.notes_other_notebooks)));
            }
            for (NotebookStore.Notebook book : books) {
                if (book.id.equals(activeNotebookId)) continue;
                addNotebookDirectoryRow(rows, book, dialog, null);
                hasResults = true;
            }
            if (!hasResults) rows.addView(bodyText(getString(R.string.notes_no_matching_notebooks)));
            if (coverMode) addCoverNotebookActions(rows, dialog);
            if (typography.readerEnabled()) readerTextStyle.apply(rows);
            scroll.scrollTo(0, 0);
        };
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence value, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence value, int start, int before, int count) {
                notebookSearch.submit(value.toString(), () -> {
                    if (dialog.isShowing()) renderDefault.run();
                }, query -> {
                    List<NotebookStore.Notebook> matchedBooks =
                            SearchPresenter.matchingNotebooks(query, books);
                    TurnMemory memory = openTurnMemory();
                    List<TurnSearch.Match> matches;
                    if (memory != null) {
                        matches = memory.search(query, TurnSearch.Scope.NOTEBOOKS, SEARCH_RESULT_LIMIT);
                    } else {
                        List<TurnSearch.NoteDocument> docs = fallbackDocs.get();
                        if (docs == null) {
                            docs = SearchPresenter.visibleNoteDocuments(store, pendingDeleteId);
                            fallbackDocs.set(docs);
                        }
                        matches = fallbackNoteSearch(query, docs, SEARCH_RESULT_LIMIT);
                    }
                    List<SearchPresenter.NoteRow> noteResults = new ArrayList<>();
                    for (TurnSearch.Match match : matches) {
                        if (match.note == null || match.note.note().id.equals(pendingDeleteId)) continue;
                        noteResults.add(SearchPresenter.noteRow(match, query, emptyNoteLabel));
                    }
                    return new SearchPresenter.NotebookSearchResult(matchedBooks, noteResults);
                }, (query, result) -> {
                    if (!dialog.isShowing()) return;
                    rows.removeAllViews();
                    for (NotebookStore.Notebook book : result.notebooks()) {
                        addNotebookDirectoryRow(rows, book, dialog, query);
                    }
                    for (SearchPresenter.NoteRow item : result.notes()) {
                        addNoteSearchRow(rows, item, dialog);
                    }
                    if (result.notebooks().isEmpty() && result.notes().isEmpty()) {
                        TextView empty = bodyText(getString(R.string.search_no_matches));
                        empty.setPadding(0, dp(Space.S), 0, dp(Space.S));
                        rows.addView(empty);
                    }
                    if (coverMode) addCoverNotebookActions(rows, dialog);
                    if (typography.readerEnabled()) readerTextStyle.apply(rows);
                    scroll.scrollTo(0, 0);
                });
            }
            @Override public void afterTextChanged(Editable value) {}
        });
        content.requestFocus();
        dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
                | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        renderDefault.run();
    }

    private void addCoverNotebookActions(LinearLayout rows, AlertDialog dialog) {
        Button add = outlineButton(getString(R.string.notes_new_notebook));
        add.setOnClickListener(view -> {
            dialog.dismiss();
            createNotebook();
        });
        rows.addView(add, touchParams());
        Button manage = outlineButton(getString(R.string.notes_manage_notebook));
        manage.setOnClickListener(view -> {
            dialog.dismiss();
            manageNotebook();
        });
        rows.addView(manage, touchParams());
    }

    private void addNotebookDirectoryRow(LinearLayout rows, NotebookStore.Notebook book,
                                         AlertDialog dialog, SearchQuery query) {
        Button row = outlineButton(query == null ? book.title : "");
        if (query != null) row.setText(highlighted(SearchPresenter.highlight(query, book.title)));
        row.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        typography.body(row, typography.bodySp());
        if (book.id.equals(activeNotebookId)) {
            row.setSelected(true);
            row.setContentDescription(getString(R.string.notes_notebook_selected, book.title));
        }
        row.setOnClickListener(view -> {
            dialog.dismiss();
            if (book.id.equals(activeNotebookId)) return;
            saveActiveNote(notes.getText().toString(), true);
            activeNotebookId = book.id;
            activeNoteId = "";
            notes.setText("");
            renderNotebookList();
        });
        rows.addView(row, touchParams());
    }

    private void addNoteSearchRow(LinearLayout rows, SearchPresenter.NoteRow item, AlertDialog dialog) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(12), dp(8), dp(12), dp(8));
        row.setMinimumHeight(dp(48));
        row.setFocusable(true);
        row.setClickable(true);
        row.setBackground(panelDrawable(palette.stroke()));
        TextView notebookView = stateText("");
        notebookView.setText(highlighted(item.notebookTitle()));
        notebookView.setSingleLine(true);
        notebookView.setEllipsize(TextUtils.TruncateAt.END);
        row.addView(notebookView);
        TextView titleView = headingText("");
        titleView.setText(highlighted(item.noteTitle()));
        titleView.setSingleLine(true);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        row.addView(titleView);
        if (!item.snippet().text().isEmpty()) {
            TextView snippetView = bodyText("");
            snippetView.setText(highlighted(item.snippet()));
            snippetView.setMaxLines(coverMode ? 2 : 3);
            snippetView.setEllipsize(TextUtils.TruncateAt.END);
            row.addView(snippetView);
        }
        String description = item.notebookTitle().text() + ". " + item.noteTitle().text()
                + (item.snippet().text().isEmpty() ? "" : ". " + item.snippet().text());
        row.setContentDescription(description);
        row.setOnClickListener(view -> {
            dialog.dismiss();
            openSearchNote(item.notebook().id, item.note().id);
        });
        rows.addView(row, touchParams());
    }

    private void openSearchNote(String notebookId, String noteId) {
        if (!legacyMigrationComplete || notebookStore == null) return;
        NotebookStore.Note target = null;
        NotebookStore.Note pending = noteUndoQueue.value();
        for (NotebookStore.Note note : NotesListRows.visible(notebookStore.notes(notebookId), pending)) {
            if (note.id.equals(noteId)) {
                target = note;
                break;
            }
        }
        if (target == null) return;
        if (notesPageEditor) leaveNoteEditor();
        flushActiveNote();
        NotesPageState.InlineSelection selected = NotesPageState.selectNote(target);
        activeNotebookId = selected.notebookId();
        activeNoteId = selected.noteId();
        setNoteTextFromStore(selected.editorText());
        renderNotebookList();
        openNote(target);
    }

    private void manageNotebook() {
        String[] actions = {getString(R.string.notes_rename_notebook),
                getString(R.string.notes_delete_notebook)};
        showAlert(new AlertDialog.Builder(this, R.style.LinkDialogTheme)
                .setTitle(R.string.notes_manage_notebook)
                .setItems(actions, (ignored, which) -> {
                    if (which == 0) renameNotebook();
                    else confirmDeleteNotebook();
                }));
    }

    private void renameNotebook() {
        NotebookStore.Notebook active = activeNotebook();
        if (active == null) return;
        EditText title = new EditText(this);
        title.setSingleLine(true);
        title.setText(active.title);
        showNotebookTitleDialog(title, active.id, active.createdAtMs,
                R.string.notes_rename_notebook, R.string.notes_save, () -> {});
    }

    private void confirmDeleteNotebook() {
        NotebookStore.Notebook active = activeNotebook();
        if (active == null) return;
        int count = notebookStore.notes(active.id).size();
        showAlert(new AlertDialog.Builder(this).setTitle(R.string.notes_delete_notebook)
                .setMessage(getResources().getQuantityString(
                        R.plurals.notes_delete_notebook_confirmation, count, count))
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.notes_delete_action, (dialog, which) -> {
                    handler.removeCallbacks(noteSaveFlush);
                    noteSaveQueue.take();
                    NotebookCleanup.clearOwnedRecords(notebookChats, notebookMemory,
                            notebookCorrections, active.id);
                    notebookStore.deleteNotebook(active.id);
                    invalidateTopicScope(TopicEntries.notebookScope(active.id));
                    writeTurnMemory(memory -> {
                        memory.detachNotebook(active.id);
                        memory.removeNotebook(active.id);
                    });
                    if (active.id.equals(askNotebookId)) askNotebookId = "";
                    if (pendingAsk != null && active.id.equals(pendingAsk.notebookId)) {
                        pendingAsk.notebookId = "";
                    }
                    if (retainedUncertainAsk != null
                            && active.id.equals(retainedUncertainAsk.notebookId)) {
                        retainedUncertainAsk.notebookId = "";
                    }
                    activeNoteId = "";
                    List<NotebookStore.Notebook> remaining = notebookStore.notebooks();
                    if (remaining.isEmpty()) {
                        activeNotebookId = NotebookMigration.DEFAULT_NOTEBOOK_ID;
                        NotebookMigration.createDefault(notebookStore, notebookChats,
                                notebookMemory, notebookCorrections, System.currentTimeMillis());
                    } else activeNotebookId = remaining.get(0).id;
                    notes.setText("");
                    renderNotebookList();
                }));
    }

    private NotebookStore.Notebook activeNotebook() {
        for (NotebookStore.Notebook notebook : notebookStore.notebooks()) {
            if (notebook.id.equals(activeNotebookId)) return notebook;
        }
        return null;
    }

    private void createNotebook() {
        EditText title = new EditText(this);
        title.setSingleLine(true);
        title.setHint(R.string.notes_notebook_name_hint);
        long createdAt = System.currentTimeMillis();
        String id = Long.toString(createdAt);
        while (notebookStore.hasNotebookId(id)) id = Long.toString(++createdAt);
        String notebookId = id;
        showNotebookTitleDialog(title, notebookId, createdAt,
                R.string.notes_new_notebook, R.string.notes_create, () -> {
                    flushActiveNote();
                    activeNotebookId = notebookId;
                    activeNoteId = "";
                    setNoteTextFromStore("");
                });
    }

    private void showNotebookTitleDialog(EditText title, String id, long createdAt,
                                         int heading, int action, Runnable onSaved) {
        AlertDialog dialog = showAlert(new AlertDialog.Builder(this).setTitle(heading)
                .setView(title).setNegativeButton(R.string.cancel, null)
                .setPositiveButton(action, null));
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            String clean = title.getText().toString().trim();
            int message = switch (notebookStore.validateNotebookTitle(id, clean)) {
                case EMPTY -> R.string.notes_notebook_name_required;
                case TOO_LONG -> R.string.notes_notebook_name_too_long;
                case FULL -> R.string.notes_notebook_limit;
                case VALID -> 0;
            };
            if (message != 0) {
                title.setError(getString(message));
                return;
            }
            NotebookStore.Notebook saved = new NotebookStore.Notebook(id, createdAt, clean);
            notebookStore.upsert(saved);
            indexNotebookNotesInTurnMemory(saved);
            onSaved.run();
            renderNotebookList();
            dialog.dismiss();
        });
    }

    private void createNote() {
        if (!legacyMigrationComplete) return;
        if (notesPageEditor) {
            navigateNotes(this::createNote);
            return;
        }
        flushActiveNote();
        if (notesPageRoot == null) openNotesPage();
        activeNoteId = nextNoteId();
        selectedNoteIndex = 0;
        showNoteEditor("", "", "");
        noteTitleInput.requestFocus();
    }

    private String nextNoteId() {
        return noteIds.next(System.currentTimeMillis());
    }

    private void openNote(NotebookStore.Note note) {
        if (!legacyMigrationComplete) return;
        flushActiveNote();
        if (notesPageRoot == null) openNotesPage();
        activeNoteId = note.id;
        selectedNoteIndex = notebookStore.notes(activeNotebookId).indexOf(note);
        showNoteEditor(note.title, note.text, noteTitle(note));
    }

    private void showNoteEditor(String title, String body, String suggestedTitle) {
        notesPageEditor = true;
        noteEditorForm = new LinearLayout(this);
        noteEditorForm.setOrientation(LinearLayout.VERTICAL);
        noteEditorForm.setPadding(dp(8), dp(8), dp(8), dp(8));
        noteEditorForm.setFocusableInTouchMode(true);
        noteTitleInput = new EditText(this);
        noteTitleInput.setId(View.generateViewId());
        noteTitleInput.setSingleLine(true);
        noteTitleInput.setSaveEnabled(false);
        noteTitleInput.setText(title);
        noteTitleInput.setSelection(0);
        noteTitleInput.setOnFocusChangeListener((view, focused) -> {
            if (!focused) {
                EditText input = (EditText) view;
                input.setSelection(0);
                input.bringPointIntoView(0);
            }
            if (coverMode) updateCoverEditorChrome();
        });
        noteTitleInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence value, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence value, int start, int before, int count) {
                clearNoteEditorError();
            }
            @Override public void afterTextChanged(Editable value) {}
        });
        noteTitleInput.setHint(suggestedTitle.isEmpty()
                ? getString(R.string.notes_editor_title_field) : suggestedTitle);
        noteTitleInput.setMinimumHeight(dp(48));
        noteTitleInput.setTextColor(themeColor(R.color.newspaper_ink));
        noteTitleInput.setHintTextColor(themeColor(R.color.you_asked_label));
        typography.headline(noteTitleInput, typography.headingSp());
        noteTitleInput.setBackground(panelDrawable(palette.stroke()));
        noteTitleInput.setPadding(dp(8), dp(8), dp(8), dp(8));
        TextView titleLabel = labelText(getString(R.string.notes_editor_title_field));
        titleLabel.setLabelFor(noteTitleInput.getId());
        if (!coverMode) noteEditorForm.addView(titleLabel, touchParams());
        noteEditorForm.addView(noteTitleInput, touchParams());

        LinearLayout bodyHeader = new LinearLayout(this);
        bodyHeader.setGravity(Gravity.CENTER_VERTICAL);
        TextView bodyLabel = labelText(getString(R.string.notes_editor_body_field));
        bodyLabel.setLabelFor(notes.getId());
        bodyHeader.addView(bodyLabel, new LinearLayout.LayoutParams(0, -2, 1f));
        Button preview = outlineButton(getString(R.string.notes_read_preview));
        preview.setOnClickListener(view -> showNoteReadPreview());
        bodyHeader.addView(preview, new LinearLayout.LayoutParams(-2, -2));
        if (!coverMode) noteEditorForm.addView(bodyHeader);
        else notes.setHint(R.string.notes_editor_body_field);
        detach(notes);
        notes.setRuled(false);
        notes.setBackground(panelDrawable(palette.stroke()));
        notes.setPadding(dp(8), dp(8), dp(8), dp(8));
        notes.setMinHeight(0);
        notes.setMinLines(1);
        notes.setMaxLines(Integer.MAX_VALUE);
        setNoteTextFromStore(body);
        LinearLayout.LayoutParams bodyParams = new LinearLayout.LayoutParams(-1, 0, 1f);
        bodyParams.topMargin = dp(Space.XS);
        noteEditorForm.addView(notes, bodyParams);

        LinearLayout actions = new LinearLayout(this) {
            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                int requiredWidth = 0;
                for (int i = 0; i < getChildCount(); i++) {
                    Button button = (Button) getChildAt(i);
                    LayoutParams params = (LayoutParams) button.getLayoutParams();
                    float labelWidth = android.text.Layout.getDesiredWidth(
                            button.getText(), button.getPaint());
                    params.width = NotesPageLayout.actionWidth(labelWidth,
                            button.getCompoundPaddingLeft() + button.getCompoundPaddingRight(),
                            dp(48));
                    params.weight = coverMode && i == 0 ? 0f : 1f;
                    requiredWidth += params.width;
                }
                boolean stack = MeasureSpec.getMode(widthSpec) != MeasureSpec.UNSPECIFIED
                        && NotesPageLayout.stackActions(MeasureSpec.getSize(widthSpec), requiredWidth);
                setOrientation(stack ? VERTICAL : HORIZONTAL);
                if (stack) {
                    for (int i = 0; i < getChildCount(); i++) {
                        LayoutParams params = (LayoutParams) getChildAt(i).getLayoutParams();
                        params.width = LayoutParams.MATCH_PARENT;
                        params.weight = 0f;
                    }
                }
                super.onMeasure(widthSpec, heightSpec);
            }
        };
        Button cancel = outlineButton(getString(coverMode
                ? R.string.notes_discard_icon : R.string.rewrite_discard));
        if (coverMode) cancel.setContentDescription(getString(R.string.rewrite_discard));
        cancel.setOnClickListener(view -> leaveNoteEditor());
        actions.addView(cancel, weightedTouchParams());
        Button rewrite = outlineButton(getString(R.string.notes_menu_rewrite));
        rewrite.setEnabled(!body.trim().isEmpty());
        rewrite.setOnClickListener(view -> showRewriteChoices());
        noteRewriteAction = rewrite;
        actions.addView(rewrite, weightedTouchParams());
        Button save = outlineButton(getString(R.string.notes_save_action));
        noteSaveAction = save;
        stylePrimaryButton(save);
        save.setOnClickListener(view -> saveEditedNote(activeNotebookId));
        actions.addView(save, weightedTouchParams());
        for (int i = 0; i < actions.getChildCount(); i++) {
            Button button = (Button) actions.getChildAt(i);
            button.setSingleLine(true);
            button.setEllipsize(TextUtils.TruncateAt.END);
            button.setMinWidth(dp(48));
            button.setMinimumWidth(dp(48));
            int padding = coverMode && i == 0 ? 0 : dp(Space.XS);
            button.setPadding(padding, 0, padding, 0);
        }
        noteEditorForm.addView(actions, touchParams());
        if (coverMode) {
            coverEditorActions = actions;
            updateCoverEditorChrome();
        } else {
            noteEditorForm.addOnLayoutChangeListener((view, l, t, r, b, ol, ot, or, ob) -> {
                boolean shortEditor = b - t < dp(232);
                titleLabel.setVisibility(shortEditor ? View.GONE : View.VISIBLE);
                bodyHeader.setVisibility(shortEditor ? View.GONE : View.VISIBLE);
            });
        }
        notesDetail.addView(noteEditorForm, new LinearLayout.LayoutParams(-1, 0, 1f));
        if (typography.readerEnabled()) readerTextStyle.apply(noteEditorForm);
        setNoteEditorVisible(true);
        noteEditorForm.requestFocus();
        if (!NotesPageLayout.split(panel, formFactor.layout)) notebookRowsScroll.scrollTo(0, 0);
    }

    private void updateCoverEditorChrome() {
        if (!coverMode || coverEditorActions == null || noteTitleInput == null) return;
        boolean compact = NotesPageLayout.compactEditor(panel, notesImeVisible);
        notesPageHeader.setVisibility(compact ? View.GONE : View.VISIBLE);
        coverEditorActions.setVisibility(compact ? View.GONE : View.VISIBLE);
        noteTitleInput.setVisibility(compact && !noteTitleInput.hasFocus() ? View.GONE : View.VISIBLE);
        int padding = dp(compact ? Space.XS : Space.S);
        noteEditorForm.setPadding(padding, padding, padding, padding);
    }

    private void saveEditedNote(String notebookId) {
        if (!notesPageEditor || noteTitleInput == null || activeNoteId.isEmpty()) return;
        String title = noteTitleInput.getText().toString().trim();
        String body = notes.getText().toString();
        if (title.isEmpty() && !NotesPageState.persist(body)) {
            showNoteEditorError(R.string.notes_editor_empty);
            return;
        }
        try {
            String previousNotebookId = activeNotebookId;
            NotebookStore.Note prior = activeNote();
            NotebookStore.Note saved = new NotebookStore.Note(activeNoteId, notebookId,
                    prior == null ? System.currentTimeMillis() : prior.createdAtMs, title, body,
                    prior == null ? java.util.Collections.emptyList() : prior.tags,
                    prior == null ? java.util.Collections.emptyList() : prior.linkIds);
            notebookStore.upsert(saved);
            indexNoteInTurnMemory(saved);
            if (!previousNotebookId.equals(notebookId)) {
                invalidateTopicScope(TopicEntries.notebookScope(previousNotebookId));
            }
            activeNotebookId = notebookId;
            leaveNoteEditor();
            if (notesPageHeader != null) {
                notesPageHeader.announceForAccessibility(getString(R.string.notes_editor_saved));
            }
        } catch (IllegalArgumentException failure) {
            showNoteEditorError(R.string.notes_editor_save_failed);
        }
    }

    private void showNoteEditorError(int messageId) {
        String message = getString(messageId);
        if (typography.readerEnabled()) {
            if (noteEditorError == null) {
                noteEditorError = bodyText("");
                noteEditorError.setTextColor(themeColor(R.color.newspaper_error));
                noteEditorError.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
                noteEditorForm.addView(noteEditorError, noteEditorForm.indexOfChild(notes) + 1,
                        touchParams());
                readerTextStyle.apply(noteEditorError);
            }
            noteEditorError.setVisibility(View.VISIBLE);
            noteEditorError.setText(message);
            TextView error = noteEditorError;
            error.post(() -> error.requestRectangleOnScreen(
                    new Rect(0, 0, error.getWidth(), error.getHeight()), false));
        } else {
            notes.setError(message);
        }
    }

    private void clearNoteEditorError() {
        if (noteEditorError != null) noteEditorError.setVisibility(View.GONE);
    }

    /** List rows by note id, so a save can refresh the active row without a rebuild. */
    private final Map<String, View> noteRows = new HashMap<>();

    private void saveActiveNote(String text) {
        saveActiveNote(text, true);
    }

    private void saveActiveNote(String text, boolean immediate) {
        if (notebookStore == null || activeNoteId == null || activeNoteId.isEmpty()) return;
        if (!NotesPageState.persist(text)) return;
        String noteId = activeNoteId;
        String notebookId = activeNotebookId;
        try {
            NotebookStore.Note prior = noteCache.get(noteId);
            if (!NotesPageState.canRestoreInline(notebookId, prior)) return;
            if (!NotesPageState.shouldSaveInline(notebookId, prior, text)) {
                if (immediate) flushPendingNoteSave();
                return;
            }
            NotebookStore.Note updated = new NotebookStore.Note(noteId, notebookId,
                    prior.createdAtMs, prior.title, text, prior.tags, prior.linkIds);
            noteCache.put(updated.id, updated);
            noteSaveQueue.enqueue(updated);
            handler.removeCallbacks(noteSaveFlush);
            if (immediate) flushPendingNoteSave();
            else handler.postDelayed(noteSaveFlush, 350);
            updateNoteRow(updated);
        } catch (IllegalArgumentException tooLarge) {
            if (error != null) error.setText(R.string.notes_note_too_long);
        }
    }

    private void updateNoteRow(NotebookStore.Note note) {
        TextView[] labels = noteRowLabels.get(note.id);
        View row = noteRows.get(note.id);
        if (labels == null || row == null) return;
        labels[0].setText(noteTitle(note));
        labels[1].setText(notePreview(note));
        row.setContentDescription(getString(R.string.notes_open_note,
                Math.max(1, notebookList.indexOfChild(row) + 1), noteRowLabel(note)));
    }

    private void flushPendingNoteSave() {
        handler.removeCallbacks(noteSaveFlush);
        NotebookStore.Note note = noteSaveQueue.take();
        if (note == null) return;
        try {
            // The preference store applies the index and record together; disk I/O is async.
            notebookStore.upsert(note);
            NotebookStore.Notebook book = indexNoteInTurnMemory(note, false);
            if (note.notebookId.equals(activeNotebookId)) {
                latestNotebookRows = TopicEntries.replaceById(
                        latestNotebookRows, note, item -> item.id);
                if (notebookTopicChipScroll != null) {
                    refreshNotebookTopics(book, latestNotebookRows);
                }
            }
        } catch (IllegalArgumentException failure) {
            if (error != null) error.setText(R.string.notes_note_too_long);
        }
    }

    private void flushActiveNote() {
        if (!notesPageEditor && notes != null) saveActiveNote(notes.getText().toString(), true);
        flushPendingNoteSave();
    }

    private void putWrapCard(LinearLayout parent, View card, int minimumHeightDp,
                             int gapDp) {
        detach(card);
        card.setMinimumHeight(dp(minimumHeightDp));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(gapDp);
        parent.addView(card, params);
    }

    private void arrangeArticles() {
        if (answers == null) return;
        // Only answers carries a LayoutTransition here; the column groups never do.
        removeAllViewsNow(answers);
        leftColumn.removeAllViews();
        rightColumn.removeAllViews();
        columns.removeAllViews();
        int columnCount = FormFactorLayoutPolicy.answerColumns(panel, formFactor.layout,
                contentWidthDp, coverMode, paneOrder.size());
        if (coverMode && !frontPageEnabled) {
            arrangeCoverArticles();
        } else if (columnCount == 1) {
            List<String> ordered = orderedDevicePanes();
            mountedPanes.clear();
            mountedPanes.addAll(ordered);
            for (int i = 0; i < ordered.size(); i++) {
                PaneViews pane = paneViews.get(ordered.get(i));
                typography.body(pane.answer, answerBodySp());
                putWrapCard(answers, pane.card, LaneCardLayout.MIN_LANE_DP,
                        LaneCardLayout.gapDp(i));
            }
        } else {
            // Phone answers stay left; computer answers stay right. The primary
            // computer answer leads its column.
            List<String> ordered = orderedDevicePanes();
            mountedPanes.clear();
            mountedPanes.addAll(ordered);
            int bodySp = FormFactorLayoutPolicy.flipLedgerInner(panel)
                    ? answerBodySp() : typography.bodySp();
            for (String pane : paneOrder) {
                typography.body(paneViews.get(pane).answer, bodySp);
            }
            LinearLayout.LayoutParams columnsParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            columnsParams.topMargin = dp(LaneCardLayout.CARD_GAP_DP);
            if (!ordered.isEmpty()) {
                columns.addView(leftColumn, new LinearLayout.LayoutParams(0,
                        LinearLayout.LayoutParams.WRAP_CONTENT, 0.5f));
                LinearLayout.LayoutParams rightParams = new LinearLayout.LayoutParams(0,
                        LinearLayout.LayoutParams.WRAP_CONTENT, 0.5f);
                rightParams.leftMargin = dp(LaneCardLayout.CARD_GAP_DP);
                columns.addView(rightColumn, rightParams);
                answers.addView(columns, columnsParams);
                if (foldSplit() && DesignTokens.active != null) {
                    columnHeadingPhone = columnHeading(R.string.device_phone_kicker);
                    columnHeadingComputer = columnHeading(R.string.device_computer_kicker);
                    leftColumn.addView(columnHeadingPhone);
                    rightColumn.addView(columnHeadingComputer);
                    refreshColumnHeadings();
                }
                for (String pane : ordered) {
                    JSONObject lane = paneOf(snapshot, pane);
                    DeviceLayoutPolicy.Side side = DeviceLayoutPolicy.side(pane,
                            lane == null ? "" : lane.optString("kind"));
                    DeviceLayoutPolicy.Side placed = DeviceLayoutPolicy.column(side,
                            leftColumn.getChildCount(), rightColumn.getChildCount());
                    LinearLayout target = placed == DeviceLayoutPolicy.Side.PHONE
                            ? leftColumn : rightColumn;
                    boolean first = target.getChildCount() == 0
                            || target.getChildCount() == 1 && foldSplit() && DesignTokens.active != null;
                    putWrapCard(target, paneViews.get(pane).card, LaneCardLayout.MIN_LANE_DP,
                            first ? 0 : LaneCardLayout.CARD_GAP_DP);
                }
            }
        }
        refreshFoldAnswerColumns();
        updateNoSelectionCard();
        resultsScroll.post(() -> {
            revealVisible(!initialRevealDone);
            syncWorkingAnimation();
        });
    }

    private void refreshFoldAnswerColumns() {
        if (!foldSplit() || leftColumn.getParent() != columns) return;
        FormFactorLayoutPolicy.FoldAnswerColumns layout = FormFactorLayoutPolicy.foldAnswerColumns(
                columnHasAnswer(leftColumn), columnHasAnswer(rightColumn), dp(LaneCardLayout.CARD_GAP_DP));
        setVisibilityIfNeeded(leftColumn, layout.phone() ? View.VISIBLE : View.GONE);
        setVisibilityIfNeeded(rightColumn, layout.computer() ? View.VISIBLE : View.GONE);
        setTopMargin(columns, layout.phone() || layout.computer() ? dp(LaneCardLayout.CARD_GAP_DP) : 0);
        LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) rightColumn.getLayoutParams();
        if (params.leftMargin != layout.gap()) {
            params.leftMargin = layout.gap();
            rightColumn.setLayoutParams(params);
        }
    }

    private static boolean columnHasAnswer(LinearLayout column) {
        // Child 0 is the device heading.
        for (int i = 1; i < column.getChildCount(); i++) {
            if (column.getChildAt(i).getVisibility() == View.VISIBLE) return true;
        }
        return false;
    }

    private void updateNoSelectionCard() {
        if (answers == null || noSelectionCard == null) return;
        boolean noModelSelected = snapshot != null && laneSelection.selected(
                paneNames(snapshot), readyPanes(snapshot)).isEmpty();
        if (!noModelSelected) {
            detach(noSelectionCard);
        } else if (noSelectionCard.getParent() != answers) {
            detach(noSelectionCard);
            answers.addView(noSelectionCard, frontPageEnabled ? Math.min(1, answers.getChildCount()) : 0, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));
            resultsScroll.post(() -> revealVisible(false));
        }
    }

    private List<String> orderedDevicePanes() {
        Map<String, String> kinds = new HashMap<>();
        for (String pane : paneOrder) {
            JSONObject lane = paneOf(snapshot, pane);
            kinds.put(pane, lane == null ? "" : lane.optString("kind"));
        }
        return DeviceLayoutPolicy.orderedPanes(paneOrder, kinds);
    }

    private boolean readReducedMotion() {
        float scale = animatorScale();
        float transition = Settings.Global.getFloat(getContentResolver(),
                Settings.Global.TRANSITION_ANIMATION_SCALE, 1f);
        boolean remove = Settings.Secure.getInt(getContentResolver(),
                "accessibility_remove_animations", 0) != 0;
        // Animator scale 0, transition scale 0, "Remove animations", or animators disabled.
        return MotionPolicy.motionOff(scale, transition, remove, ValueAnimator.areAnimatorsEnabled());
    }

    private float animatorScale() {
        return Settings.Global.getFloat(getContentResolver(),
                Settings.Global.ANIMATOR_DURATION_SCALE, 1f);
    }

    private void setHeaderCollapse(int scrollY) {
        if (frontPageEnabled) return;
        float fraction = landscapeLayout || compactImeVisible || coverCompactMasthead ? 1f
                : reduceMotionEnabled ? (scrollY > 0 ? 1f : 0f)
                : NewspaperLayoutDecision.collapseFraction(scrollY, dp(88));
        if (fraction == lastCollapseFraction) return;
        lastCollapseFraction = fraction;
        ViewGroup.LayoutParams params = mastheadBlock.getLayoutParams();
        int step = dp(4);
        if (fraction == 0f && mastheadBlock.getHeight() > expandedMastheadHeightPx) {
            expandedMastheadHeightPx = mastheadBlock.getHeight();
        }
        int naturalHeight = expandedMastheadHeightPx > 0
                ? expandedMastheadHeightPx : dp(88);
        int target = fraction == 0f ? ViewGroup.LayoutParams.WRAP_CONTENT
                : Math.max(0, Math.round(naturalHeight * (1f - fraction) / step) * step);
        if (params.height != target) {
            params.height = target;
            mastheadBlock.setLayoutParams(params);
        }
        // Hard hand-off, never a cross-fade: the app name is drawn once, not twice and ghosted.
        float bigAlpha = MastheadPolicy.bigAlpha(fraction);
        float smallAlpha = MastheadPolicy.smallAlpha(fraction);
        mastheadBlock.setAlpha(bigAlpha);
        smallMasthead.setAlpha(smallAlpha);
        // The hidden title must not take width from the status on narrow screens.
        smallMasthead.setVisibility(smallAlpha > 0f ? View.VISIBLE : View.GONE);
        bigMasthead.setEnabled(bigAlpha > 0f);
        smallMasthead.setEnabled(smallAlpha > 0f);
        bigMasthead.setImportantForAccessibility(fraction < 0.5f
                ? View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
                : View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        smallMasthead.setImportantForAccessibility(fraction >= 0.5f
                ? View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
                : View.IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    private void revealVisible(boolean firstLayout) {
        Rect visible = new Rect();
        if (!resultsScroll.getGlobalVisibleRect(visible)) return;
        Boolean skip = null;
        for (Map.Entry<View, NewspaperLayoutDecision.RevealOnce> item : revealStates.entrySet()) {
            View card = item.getKey();
            if (!card.isAttachedToWindow() || item.getValue().revealed()) continue;
            Rect bounds = new Rect();
            if (!card.getGlobalVisibleRect(bounds) || !Rect.intersects(bounds, visible)) continue;
            if (!item.getValue().enter(true)) continue;
            if (skip == null) {
                refreshReducedMotion();
                skip = reduceMotionEnabled;
            }
            if (NewspaperLayoutDecision.animateReveal(firstLayout, skip)) {
                card.setTranslationY(dp(12));
                card.animate().alpha(1f).translationY(0f)
                        .setDuration(MotionPolicy.durationMs(MotionPolicy.Kind.STATE, false))
                        .setInterpolator(new DecelerateInterpolator()).start();
            } else {
                card.setAlpha(1f);
                card.setTranslationY(0f);
            }
        }
    }

    private void expandArticle(String pane) {
        expandArticle(pane, false);
    }

    private void expandArticle(String pane, boolean busInspector) {
        expandArticle(pane, busInspector, false);
    }

    private void expandArticle(String pane, boolean busInspector, boolean restoring) {
        PaneViews article = paneViews.get(pane);
        if (article == null || articleDialog != null && articleDialog.isShowing()) return;
        Dialog dialog = new Dialog(this, R.style.NewspaperDialogTheme) {
            @Override public void onWindowFocusChanged(boolean hasFocus) {
                super.onWindowFocusChanged(hasFocus);
                syncWorkingAnimation();
            }
        };
        articleDialog = dialog;
        expandedPane = pane;
        // The spans belong to the previous dialog's TextView, even when its line is identical.
        expandedWorkingSpans.line = "";
        expandedUserScrolled = false;
        expandedWasDone = false;
        expandedWasPaused = false;
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(16), dp(16), dp(16), dp(12));
        page.setBackgroundColor(themeColor(R.color.newspaper_paper));
        padForSystemBars(page);
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        expandedTitle = headingText(article.heading.getText().toString());
        bar.addView(expandedTitle, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        Button close = new Button(this);
        close.setText(R.string.close);
        close.setAllCaps(false);
        typography.body(close, typography.bodySp());
        close.setTextColor(themeColor(R.color.newspaper_ink));
        close.setBackgroundResource(R.drawable.newspaper_outline);
        close.setOnClickListener(view -> dialog.dismiss());
        close.setMinWidth(dp(72));
        close.setMinHeight(dp(48));
        bar.addView(close, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        page.addView(bar);
        expandedStatus = stateText(status.getText().toString());
        page.addView(expandedStatus);
        expandedByline = bylineText("");
        copyByline(expandedByline, article.byline);
        page.addView(expandedByline);
        expandedState = stateText("");
        typography.tabular(expandedState);
        expandedState.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        expandedState.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host,
                    AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                CharSequence state = article.state.getText();
                info.setContentDescription(strokeContentDescription(state));
            }
        });
        expandedState.addOnLayoutChangeListener((view, left, top, right, bottom,
                oldLeft, oldTop, oldRight, oldBottom) -> syncWorkingAnimation());
        expandedWorkingCount = workingCountLine();
        LinearLayout expandedStateRow = new LinearLayout(this);
        expandedStateRow.setOrientation(LinearLayout.HORIZONTAL);
        expandedStateRow.setGravity(Gravity.CENTER_VERTICAL);
        expandedStateRow.addView(expandedState,
                new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        expandedStateRow.addView(expandedWorkingCount,
                new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT));
        page.addView(expandedStateRow);
        expandedScroll = new ScrollView(this) {
            private boolean resizing;

            @Override public boolean dispatchTouchEvent(MotionEvent event) {
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        expandedTouching = true;
                        expandedTouchY = event.getY();
                        break;
                    case MotionEvent.ACTION_MOVE:
                        if (Math.abs(event.getY() - expandedTouchY) > dp(2)) {
                            expandedUserScrolled = true;
                        }
                        if (expandedFollow != null && event.getY() > expandedTouchY + 1) {
                            expandedFollow.userMoved(1, 0, 1);
                        }
                        expandedTouchY = event.getY();
                        break;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        expandedTouching = false;
                        break;
                }
                return super.dispatchTouchEvent(event);
            }

            @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
                resizing = true;
                try {
                    super.onSizeChanged(w, h, oldw, oldh);
                } finally {
                    resizing = false;
                }
            }

            @Override protected int computeScrollDeltaToGetChildRectOnScreen(Rect rect) {
                // Keep the answer from jumping to the focused part on resize.
                return resizing ? 0 : super.computeScrollDeltaToGetChildRectOnScreen(rect);
            }
        };
        expandedFollow = new NewspaperLayoutDecision.FollowTail();
        final AnswerBlocksView blocks = new AnswerBlocksView(this, () -> {
            TextView text = bodyText("");
            text.setTextIsSelectable(true);
            text.setRevealOnFocusHint(false);
            return text;
        }, () -> outlineButton(getString(R.string.code_copy)),
                (view, raw, provisional, answerStart) -> setMarkdownText(view, raw, true, provisional, answerStart),
                message -> showTextNotice(dialog.getWindow(), message, Toast.LENGTH_SHORT, true),
                dp(Space.M));
        expandedBlocks = blocks;
        expandedScroll.addView(blocks.view(), new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT));
        expandedScroll.setOnScrollChangeListener((view, x, y, oldX, oldY) -> {
            if (expandedProgrammaticScroll) return;
            if (expandedFollow != null && expandedBlocks != null) {
                if (expandedTouching || expandedUserScrolled) {
                    int max = ScrollPolicy.maxScroll(expandedBlocks.view().getHeight(),
                            expandedScroll.getHeight(), expandedScroll.getPaddingTop(),
                            expandedScroll.getPaddingBottom());
                    expandedFollow.userMoved(oldY, y, max);
                }
                if (expandedTouching && y != oldY) expandedUserScrolled = true;
            }
        });
        LinearLayout.LayoutParams body = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1);
        body.topMargin = dp(Space.L);
        page.addView(expandedScroll, body);
        expandedSaveToNotes = outlineButton(getString(R.string.save_to_notes));
        expandedSaveToNotes.setOnClickListener(view -> saveCardToNotes(pane));
        expandedFollowUp = outlineButton(getString(R.string.follow_up));
        expandedFollowUp.setOnClickListener(view -> {
            HistoryStore.Issue anchor = liveFollowUpAnchor(pane);
            if (anchor != null) beginFollowUp(anchor, pane, dialog);
        });
        page.addView(followUpActions(expandedSaveToNotes, expandedFollowUp), touchParams());
        if (busInspector) {
            busInspectorRetry = outlineButton(getString(R.string.lane_retry));
            busInspectorRetry.setOnClickListener(view -> retryLane(pane, false));
            page.addView(busInspectorRetry, touchParams());
            syncInspectorRetry();
        }
        dialog.setContentView(page);
        dialog.setOnDismissListener(ignored -> {
            blocks.release();
            if (expandedBlocks == blocks) expandedBlocks = null;
            if (articleDialog == dialog) {
                articleDialog = null;
                expandedPane = null;
                expandedState = null;
                expandedWorkingCount = null;
                expandedStatus = null;
                expandedTitle = null;
                expandedByline = null;
                expandedScroll = null;
                expandedSaveToNotes = null;
                expandedFollowUp = null;
                busInspectorRetry = null;
                expandedFollow = null;
                expandedTouching = false;
                expandedUserScrolled = false;
                expandedWasDone = false;
                expandedWasPaused = false;
                expandedWorkingSpans.line = "";
                expandedWorkingAnimated = false;
                syncWorkingAnimation();
            }
        });
        updateExpanded(article, !restoring);
        refreshReducedMotion();
        Window window = dialog.getWindow();
        if (window != null && reduceMotionEnabled) window.setWindowAnimations(0);
        dialog.show();
        if (window != null) {
            window.setLayout(WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT);
        }
        applyPaletteToDialog(dialog);
        syncWorkingAnimation();
    }

    private void restoreExpandedReader() {
        ExpandedReaderPosition saved = pendingExpandedReader;
        pendingExpandedReader = null;
        if (saved == null || articleDialog != null || pairingPending) return;
        PaneViews article = paneViews.get(saved.pane());
        JSONObject answer = answerOf(snapshot, saved.pane());
        if (article == null || !saved.matches(article.renderedAnswerId)
                || answer == null || !saved.matches(answer.optString("id"))) return;
        expandArticle(saved.pane(), saved.busInspector(), true);
        expandedUserScrolled = saved.userScrolled();
        if (!saved.following()) expandedFollow.userMoved(1, 0, 1);
        ScrollView scroll = expandedScroll;
        AnswerBlocksView blocks = expandedBlocks;
        scroll.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            @Override public boolean onPreDraw() {
                scroll.getViewTreeObserver().removeOnPreDrawListener(this);
                if (expandedScroll == scroll && expandedBlocks == blocks
                        && saved.matches(article.renderedAnswerId)) {
                    boolean streaming = progressing(answerOf(snapshot, saved.pane()));
                    expandedProgrammaticScroll = true;
                    int wanted = saved.followsStream(streaming)
                            ? snappedScrollY(scroll, blocks, Integer.MAX_VALUE)
                            : blocks.scrollYForAnchor(saved.anchor());
                    scroll.scrollTo(0, wanted);
                    expandedProgrammaticScroll = false;
                }
                return true;
            }
        });
    }

    private void updateExpanded(PaneViews article) {
        updateExpanded(article, true);
    }

    private void updateExpanded(PaneViews article, boolean alignScroll) {
        if (!article.pane.equals(expandedPane) || expandedBlocks == null) return;
        expandedSaveToNotes.setVisibility(canSaveAnswer(article) ? View.VISIBLE : View.GONE);
        expandedFollowUp.setVisibility(canFollowUp(article) ? View.VISIBLE : View.GONE);
        setIfChanged(expandedTitle, article.heading.getText().toString());
        copyByline(expandedByline, article.byline);
        expandedWorkingSpans.line = "";
        setIfChanged(expandedWorkingCount, "");
        setIfChanged(expandedState, "");
        boolean changed = expandedBlocks.update(article.rawAnswer,
                PcPausePolicy.openState(article.lastRenderedState), provisionalAnswer(article.answer), !coverMode);
        boolean done = article.lastRenderedState.equals("done");
        boolean paused = article.lastRenderedState.equals("paused");
        boolean reachedDone = done && !expandedWasDone;
        expandedWasDone = done;
        boolean reachedPaused = paused && !expandedWasPaused;
        expandedWasPaused = paused;
        boolean followTail = expandedFollow != null && expandedFollow.following();
        ScrollView targetScroll = expandedScroll;
        AnswerBlocksView targetAnswer = expandedBlocks;
        if (alignScroll && ScrollPolicy.shouldAlign(changed, reachedDone, reachedPaused, expandedTouching)) {
            targetScroll.post(() -> {
                if (expandedScroll != targetScroll || expandedBlocks != targetAnswer) return;
                String currentState = article.lastRenderedState;
                int wanted = "done".equals(currentState)
                        ? (expandedUserScrolled ? targetScroll.getScrollY() : 0)
                        : "paused".equals(currentState) ? targetScroll.getScrollY()
                        : followTail && expandedFollow != null && expandedFollow.following()
                        ? Integer.MAX_VALUE : targetScroll.getScrollY();
                expandedProgrammaticScroll = true;
                targetScroll.scrollTo(0, snappedScrollY(targetScroll, targetAnswer, wanted));
                expandedProgrammaticScroll = false;
            });
        }
        syncWorkingAnimation();
    }

    @Override
    protected void onStart() {
        super.onStart();
        readerSaveGate.started();
        if (pendingAsk == null && !SEND_LANE.busy()) askRecovery.syncUnknownMarker(
                getPreferences(MODE_PRIVATE).getBoolean(PREF_UNRESOLVED_ASK, false));
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        visible = true;
        if (panelRewrite != null) finishPanelRewrite();
        IntentFilter filter = new IntentFilter(LinkWatcherService.ACTION_CABLE_CHANGED);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(cableReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(cableReceiver, filter, LinkWatcherService.CABLE_PERMISSION, null);
        }
        cableConnected = designCable != null ? designCable : LinkWatcherService.cableConnected(this);
        CABLE_SNAPSHOTS.observe(cableConnected);
        Intent battery = Build.VERSION.SDK_INT >= 33
                ? registerReceiver(batteryReceiver,
                        new IntentFilter(Intent.ACTION_BATTERY_CHANGED), Context.RECEIVER_NOT_EXPORTED)
                : registerReceiver(batteryReceiver,
                        new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        showBattery(battery);
        IntentFilter day = new IntentFilter();
        for (String action : DatelineClock.CHANGE_ACTIONS) day.addAction(action);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(dayReceiver, day, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(dayReceiver, day);
        }
        refreshEditionDate();
        awaitingReplugSnapshot = false;
        LinkWatcherService.start(this);
        if (foldRestored) {
            foldRestored = false;
            renderLinkBanner(false, hasVisiblePcWork());
            setMainStatus(getString(R.string.checking_connection));
            updateButtons();
        } else {
            showWaiting();
        }
        if (SEND_LANE.busy()) {
            updateButtons();
        }
        schedule(0);
    }

    static boolean isResumed() {
        return resumed;
    }

    private void refreshReducedMotion() {
        boolean wasReduced = reduceMotionEnabled;
        reduceMotionEnabled = readReducedMotion();
        if (frontScoreboard != null) frontScoreboard.setReducedMotion(reduceMotionEnabled);
        if (wasReduced == reduceMotionEnabled) return;
        applySmoothGrowth();
        if (reduceMotionEnabled && busSpine != null) {
            busSpine.removeCallbacks(busFrame);
            busFramePosted = false;
        }
        updateBusFrames(false);
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        refreshEditionDate();
        refreshReducedMotion();
        updateBusFrames(false);
        lastCollapseFraction = -1f;
        if (resultsScroll != null) setHeaderCollapse(resultsScroll.getScrollY());
        getSystemService(NotificationManager.class).cancel(LinkWatcherService.LINK_ID);
        syncWorkingAnimation();
        startHeatMeter();
        // onRestoreInstanceState has finished before a retained result can clear the draft.
        SEND_LANE.attach(sendListener);
        ACTION_LANE.attach(actionListener);
        deliverFollowUpPack();
        phoneConnection.resume();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        syncWorkingAnimation();
            if (!hasFocus) for (ValueAnimator animator : laneStrokeAnimations.values()) animator.pause();
        else for (ValueAnimator animator : laneStrokeAnimations.values()) animator.resume();
    }

    @Override
    protected void onPause() {
        SEND_LANE.detach(sendListener);
        ACTION_LANE.detach(actionListener);
        FOLLOW_UP_PREPARATION.detach(followUpPackListener);
        resumed = false;
        if (busSpine != null) busSpine.removeCallbacks(busFrame);
        busFramePosted = false;
        stopHeatMeter();
        stopWorkingAnimation();
        super.onPause();
    }

    @Override
    protected void onStop() {
        readerSaveGate.stopped(liveExpandedReader());
        flushActiveNote();
        SEND_LANE.detach(sendListener);
        ACTION_LANE.detach(actionListener);
        stopWorkingAnimation();
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        visible = false;
        followUpConnectionChecked = false;
        handler.removeCallbacks(checkPanelRewrite);
        CABLE_SNAPSHOTS.invalidate();
        revealSubmittedQuestion = false;
        unregisterReceiver(cableReceiver);
        unregisterReceiver(batteryReceiver);
        unregisterReceiver(dayReceiver);
        handler.removeCallbacks(poll);
        resultsScroll.removeCallbacks(settleDeviceBand);
        pageReader.nextRestore();
        // Keep measured start/duration so the timing card does not fall back to dashes
        // after a flip, cover switch, or brief background. elapsedRealtime
        // survives process death until reboot; it is persisted in saveLatestRequest.
        if (isChangingConfigurations() && retainedPage == null) retainedPage = captureRetainedPage();
        snapshot = null;
        updateNoSelectionCard();
        stopWaitingForId = false;
        reachable = false;
        setOffline(false);
        awaitingReplugSnapshot = false;
        pausedAfterFreshSnapshot = false;
        lastGoodPcAtMs = 0;
        lastPcLiveAtMs = 0;
        latestAskedSeconds = 0;
        setIfChanged(question, "");
        question.setVisibility(View.GONE);
        clearNewspaperContent();
        hidePairingUi();
        applyComposerState();
        updateButtons();
        super.onStop();
    }

    private RetainedPage captureRetainedPage() {
        JSONObject data = pairingPending ? null : snapshot;
        List<String> panes = data == null ? Collections.emptyList() : paneNames(data);
        PageScrollAnchor.Position anchor = data == null ? null : capturePageAnchor();
        String selected = coverMode ? coverExcerptPane : readingLane;
        if (foldFrontPage() && selected.isEmpty() && !mountedPanes.isEmpty()) {
            selected = mountedPanes.get(0);
        }
        selected = PostureContinuity.selectLane(selected, anchor,
                laneSelection.selected(panes, readyPanes(data)));
        CharSequence draft = composeFocus.editing() && focusEditor != null
                ? focusEditor.getText() : prompt.getText();
        return new RetainedPage(data, new PostureContinuity(
                data == null ? "" : latestQuestion, answerField(data, panes, "state"),
                answerField(data, panes, "text"), selected, draft.toString(), anchor), null, offline,
                foldingState);
    }

    @Override
    public Object onRetainNonConfigurationInstance() {
        RetainedPage page = retainedPage == null ? captureRetainedPage() : retainedPage;
        RetainedNotes notesState = captureNotes();
        handler.removeCallbacks(checkPanelRewrite);
        panelRewrite = null;
        return new RetainedPage(page.snapshot(), page.continuity(), notesState, page.offline(), foldingState);
    }

    private RetainedNotes captureNotes() {
        EditText title = notesPageEditor ? noteTitleInput : null;
        RewriteDraft rewrite = rewritePanel == null ? null : new RewriteDraft(
                rewritePanelSource, rewriteResult, rewriteMode, rewriteShape,
                rewritePreviewReady, panelRewrite);
        return new RetainedNotes(activeNotebookId, activeNoteId, notesPageRoot != null,
                title == null ? null : title.getText().toString(), notes.getText().toString(),
                title == null ? -1 : title.getSelectionStart(), title == null ? -1 : title.getSelectionEnd(),
                notes.getSelectionStart(), notes.getSelectionEnd(),
                title != null && title.hasFocus(), notes.hasFocus(), rewrite,
                noteUndoQueue.value(), noteDeleteAt, appliedRewrite);
    }

    private void restoreNotes(RetainedNotes saved) {
        activeNotebookId = saved.notebookId();
        activeNoteId = "";
        setNoteTextFromStore("");
        if (saved.pendingDelete() != null) {
            noteUndoQueue.enqueue(saved.pendingDelete());
            noteDeleteAt = saved.deleteAt();
            long remaining = noteDeleteAt - SystemClock.elapsedRealtime();
            if (remaining > 0) handler.postDelayed(commitNoteDelete, remaining);
            else commitPendingNoteDelete();
        }
        renderNotebookList();
        boolean sameNotebook = saved.notebookId().equals(activeNotebookId);
        if (saved.pageOpen()) openNotesPage();
        if (sameNotebook && saved.title() != null && notesPageRoot != null) {
            activeNoteId = saved.noteId();
            showNoteEditor(saved.title(), saved.body(), "");
            if (saved.titleFocused() && noteTitleInput.requestFocus()) {
                restoreNoteSelection(noteTitleInput, saved.titleStart(), saved.titleEnd());
            }
        } else if (sameNotebook && NotesPageState.canRestoreInline(
                activeNotebookId, noteCache.get(saved.noteId()))) {
            activeNoteId = saved.noteId();
            setNoteTextFromStore(saved.body());
        }
        boolean restoredTarget = sameNotebook && activeNoteId.equals(saved.noteId())
                && (saved.title() == null || notesPageEditor);
        if (restoredTarget) {
            if (saved.bodyFocused()) notes.requestFocus();
            restoreNoteSelection(notes, saved.bodyStart(), saved.bodyEnd());
        }
        if (restoredTarget) bindRewriteUndo(saved.appliedRewrite());
        RewriteDraft rewrite = saved.rewrite();
        if (rewrite != null && restoredTarget && notesPageRoot != null
                && rewrite.source().contentEquals(notes.getText())) {
            showRewriteChoices();
            rewriteMode = rewrite.mode();
            rewriteShape = rewrite.shape();
            rewriteResult = rewrite.result();
            panelRewrite = rewrite.work();
            renderRewritePanel(rewrite.preview());
            if (panelRewrite != null) showRunningRewrite();
        } else if (rewrite != null && rewrite.work() != null) {
            rewrite.work().cancel();
        }
    }

    private static void restoreNoteSelection(EditText editor, int start, int end) {
        if (start >= 0 && end >= 0) {
            editor.setSelection(Math.min(start, editor.length()), Math.min(end, editor.length()));
        }
    }

    private ExpandedReaderPosition liveExpandedReader() {
        if (articleDialog != null && articleDialog.isShowing() && expandedScroll != null && expandedBlocks != null) {
            PaneViews article = paneViews.get(expandedPane);
            if (article != null) {
                return new ExpandedReaderPosition(expandedPane, article.renderedAnswerId,
                        expandedBlocks.anchorAt(expandedScroll.getScrollY()), expandedUserScrolled,
                        expandedFollow != null && expandedFollow.following(), busInspectorRetry != null);
            }
        }
        return null;
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        state.putBoolean("termux_permission_pending", phoneConnection.permissionPending());
        state.putString("notebook_tab", notebookTab.name());
        if (noteActionDialog != null && noteActionDialog.isShowing() && noteActionDraft != null) {
            state.putString("note_action", noteActionDraft.action().name());
            state.putString("note_action_notebook_id", activeNotebookId);
            state.putString("note_action_id", noteActionDraft.noteId());
            state.putString("note_action_text", noteActionInput.getText().toString());
        }
        if (notesPageRoot != null) {
            state.putString("notebook_scroll_id", activeNotebookId);
            state.putInt("notebook_scroll_y", pendingNotebookScrollY >= 0
                    ? pendingNotebookScrollY : notebookRowsScroll.getScrollY());
            if (pendingRailJump != null) state.putString("notebook_jump_id", pendingRailJump.id);
        }
        if (notebookMemoryDialog != null && notebookMemoryDialog.isShowing()) {
            state.putString("notebook_memory_editor_id", notebookMemoryEditorId);
            state.putString("notebook_memory_draft", notebookMemoryEditor.getText().toString());
        }
        if (correctionEditor != null && correctionEditor.dialog().isShowing()) {
            state.putString("notebook_correction_id", correctionEditor.notebookId());
            state.putString("notebook_correction_wrong", correctionEditor.wrong().getText().toString());
            state.putString("notebook_correction_right", correctionEditor.right().getText().toString());
        }
        if (composeFocus.editing() && focusEditor != null) {
            state.putInt("compose_selection_start", focusEditor.getSelectionStart());
            state.putInt("compose_selection_end", focusEditor.getSelectionEnd());
            copyFocusTextToPrompt();
        }
        if (SavedDraft.fits(prompt.getText(), 4096)) {
            state.putString("prompt", prompt.getText().toString());
        }
        state.putLong("draft_revision", draftRevision);
        state.putLong("draft_send_token", draftSendToken);
        state.putBoolean("compose_focus", composeFocus.editing());
        if (composeFocus.editing() && followUpAnchor != null) {
            state.putString("follow_up_anchor", followUpAnchor.id);
            state.putString("follow_up_pane", followUpPane);
            state.putString("follow_up_notebook", followUpNotebookId);
            state.putInt("follow_up_source", followUpSource.ordinal());
            FollowUpPreparation.Request pending = FOLLOW_UP_PREPARATION.pending();
            state.putBoolean("follow_up_preparing", pending != null
                    && pending.draft().equals(currentFollowUpDraft()));
        }
        String noticeDraft = sendState.noticeDraft();
        if (noticeDraft != null && SavedDraft.fits(noticeDraft, 4096)) {
            state.putString("not_sent", noticeDraft);
            state.putBoolean("send_unconfirmed", sendState.notice() == SendState.Notice.UNCONFIRMED);
            state.putBoolean("send_notice_announced", sendState.unconfirmedAnnounced());
        }
        ExpandedReaderPosition reader = readerSaveGate.forSave(liveExpandedReader(), pendingExpandedReader);
        if (reader != null) {
            state.putString("expanded_pane", reader.pane());
            state.putString("expanded_answer_id", reader.answerId());
            if (reader.anchor() != null) {
                state.putInt("expanded_source_offset", reader.anchor().sourceOffset());
                state.putInt("expanded_viewport_offset", reader.anchor().viewportOffset());
            }
            state.putBoolean("expanded_user_scrolled", reader.userScrolled());
            state.putBoolean("expanded_following", reader.following());
            state.putBoolean("expanded_bus_inspector", reader.busInspector());
        }
        if (notesPageEditor && noteTitleInput != null) {
            if (SavedDraft.fits(noteTitleInput.getText(), NotebookStore.MAX_TITLE_BYTES)
                    && SavedDraft.fits(notes.getText(), NotebookStore.MAX_TEXT_BYTES)) {
                saveNoteDraftState(state);
            } else {
                state.putBoolean("note_draft_too_large", true);
            }
        }
        super.onSaveInstanceState(state);
    }

    private void saveNoteDraftState(Bundle state) {
        state.putString("note_draft_notebook", activeNotebookId);
        state.putString("note_draft_id", activeNoteId);
        state.putString("note_draft_title", noteTitleInput.getText().toString());
        state.putString("note_draft_body", notes.getText().toString());
        state.putBoolean("note_draft_title_focused", noteTitleInput.hasFocus());
        state.putInt("note_draft_title_start", noteTitleInput.getSelectionStart());
        state.putInt("note_draft_title_end", noteTitleInput.getSelectionEnd());
        state.putInt("note_draft_body_start", notes.getSelectionStart());
        state.putInt("note_draft_body_end", notes.getSelectionEnd());
        if (rewritePanel != null && rewritePreviewReady
                && rewriteTargetIsCurrent(rewritePanelNoteId, rewritePanelNotebookId,
                rewritePanelSource, rewritePanelSourceRevision)) {
            RewritePreview.Saved preview = RewritePreview.Saved.restore(
                    rewriteResult, rewriteMode.name(), rewriteShape.name());
            if (preview != null) {
                state.putString("rewrite_preview", preview.result());
                state.putString("rewrite_preview_mode", preview.mode().name());
                state.putString("rewrite_preview_shape", preview.shape().name());
            }
        }
    }

    @Override
    protected void onRestoreInstanceState(Bundle state) {
        String savedPrompt = state.getString("prompt", "");
        long savedRevision = state.getLong("draft_revision", 0);
        super.onRestoreInstanceState(state);
        // Restoring the EditText can invoke its watcher even without a user edit.
        if (savedPrompt.contentEquals(prompt.getText())) draftRevision = savedRevision;
        // onCreate rebuilds the editor and its active IDs via restoreNotes(RetainedNotes) before this callback.
        if (notesPageEditor && Objects.equals(activeNotebookId, state.getString("note_action_notebook_id"))) {
            NoteActions.EditDraft edit = NoteActions.EditDraft.restore(
                    state.getString("note_action"), state.getString("note_action_id"),
                    state.getString("note_action_text"), activeNoteId);
            if (edit != null) editNoteAction(edit);
        }
    }

    @Override
    protected void onDestroy() {
        FOLLOW_UP_PREPARATION.detach(followUpPackListener);
        if (isFinishing()) FOLLOW_UP_PREPARATION.cancel();
        foldingWindow.close();
        flushActiveNote();
        handler.removeCallbacks(commitNoteDelete);
        handler.removeCallbacks(hideRewriteUndo);
        if (!recreating && !isChangingConfigurations() && noteUndoQueue.pending()) commitPendingNoteDelete();
        for (ValueAnimator animator : laneStrokeAnimations.values()) animator.cancel();
        laneStrokeAnimations.clear();
        if (focusMotion != null) focusMotion.cancel();
        unregisterFocusBack();
        handler.removeCallbacks(poll);
        historySearch.cancel();
        notebookSearch.cancel();
        historyTopicRequestId.incrementAndGet();
        notebookTopicRequestId.incrementAndGet();
        if (isFinishing()) {
            topicChipRow.clearAll();
            topicGroupsCache.clearAll();
        }
        if (quitting) network.shutdown();
        else network.shutdownNow();
        cancelRewrite();
        cancelPanelRewrite();
        rewriteNetwork.shutdown();
        if (menuPopup != null) menuPopup.dismiss();
        if (quitProgressDialog != null) quitProgressDialog.dismiss();
        if (modelSelectionDialog != null) modelSelectionDialog.dismiss();
        if (historyDialog != null) historyDialog.dismiss();
        if (backIssueDialog != null) backIssueDialog.dismiss();
        if (settingsDialog != null) settingsDialog.dismiss();
        for (Dialog alert : openAlerts) alert.dismiss();
        openAlerts.clear();
        if (infoDialog != null) {
            infoDialog.dismiss();
            infoDialog = null;
        }
        if (articleDialog != null) {
            articleDialog.dismiss();
            articleDialog = null;
        }
        super.onDestroy();
    }

    private boolean isBusy() { return acting || SEND_LANE.busy() || ACTION_LANE.busy(); }

    private void schedule(long delayMs) {
        handler.removeCallbacks(poll);
        if (visible && !isBusy() && !polling && !quitting) handler.postDelayed(poll, delayMs);
    }

    private void refresh() {
        if (!visible || polling || isBusy() || quitting || phoneConnection.permissionPending()) return;
        if (phoneConnection.pollPhonePort(resumed)) return;
        refreshPhoneApi();
    }

    private void refreshPhoneApi() {
        polling = true;
        long generation = laneActionGeneration;
        long cableGeneration = CABLE_SNAPSHOTS.generation();
        network.execute(() -> {
            try {
                JSONObject fresh = client.getSnapshot();
                handler.post(() -> {
                    polling = false;
                    if (!visible || isBusy() || quitting) return;
                    if (generation != laneActionGeneration || !CABLE_SNAPSHOTS.accepts(cableGeneration)) {
                        schedule(0);
                        return;
                    }
                    reachable = true;
                    showSnapshot(fresh);
                    schedule(phoneConnection.apiPollDelay(pollDelay(fresh)));
                });
            } catch (IOException | JSONException failure) {
                handler.post(() -> {
                    polling = false;
                    if (!visible || isBusy() || quitting) return;
                    if (generation != laneActionGeneration || !CABLE_SNAPSHOTS.accepts(cableGeneration)) {
                        schedule(0);
                        return;
                    }
                    reachable = false;
                    showOffline(failure);
                    schedule(phoneConnection.apiPollDelay(2000));
                });
            }
        });
    }

    private void probePhonePort() {
        polling = true;
        updateButtons();
        network.execute(() -> {
            PhoneServiceStartup.Ports ports = PhoneServiceStartup.probe(PhoneServiceStartup::probePort);
            handler.post(() -> finishPhoneProbe(ports));
        });
    }

    private void finishPhoneProbe(PhoneServiceStartup.Ports ports) {
        polling = false;
        if (visible && resumed && !isBusy() && !quitting) {
            phoneConnection.finishProbe(ports);
        }
        updateButtons();
    }

    private void showPhoneStartupStatus(int message) {
        if (message == R.string.connecting) phoneStartupDetail = 0;
        if (message == R.string.phone_service_starting) reachable = false;
        setIfChanged(error, "");
        applyErrorView();
        setMainStatus(getString(message));
        updateButtons();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        phoneConnection.permissionResult(requestCode);
    }

    private void phoneStartupFailed(int detail) {
        phoneStartupDetail = detail;
        reachable = false;
        showOffline(null);
    }

    private static long pollDelay(JSONObject data) {
        JSONObject gpu = data.optJSONObject("gpu");
        JSONObject link = gpu == null ? null : gpu.optJSONObject("link");
        for (String pane : paneNames(data)) {
            if (progressing(answerOf(data, pane))) return 500;
        }
        if (link != null && link.optJSONObject("pending") != null) return 1000;
        return 2000;
    }

    private static List<String> paneNames(JSONObject data) {
        List<String> modelsInOrder = new ArrayList<>();
        JSONArray models = data == null ? null : data.optJSONArray("models");
        for (int i = 0; models != null && i < models.length(); i++) {
            JSONObject model = models.optJSONObject(i);
            String pane = model == null ? "" : model.optString("pane");
            if (model != null && PaneKeys.modelKindMatches(pane, model.optString("kind"))
                    && !PhoneModelGate.hidden(model.optString("label"), model.optString("model"),
                    model.optString("id"), model.optString("maker"))) {
                modelsInOrder.add(pane);
            }
        }
        return PaneKeys.orderedPanes(modelsInOrder);
    }

    private static JSONObject paneOf(JSONObject data, String pane) {
        if (data == null || !PaneKeys.valid(pane)) return null;
        if (!PaneKeys.extra(pane)) return data.optJSONObject(pane);
        JSONArray models = data.optJSONArray("models");
        for (int i = 0; models != null && i < models.length(); i++) {
            JSONObject model = models.optJSONObject(i);
            if (model != null && pane.equals(model.optString("pane"))
                    && PaneKeys.modelKindMatches(pane, model.optString("kind"))) return model;
        }
        return null;
    }

    private Map<String, Boolean> readyPanes(JSONObject data) {
        Map<String, Boolean> ready = new HashMap<>();
        for (String pane : paneNames(data)) {
            JSONObject view = paneOf(data, pane);
            ready.put(pane, "gpu".equals(pane) ? gpuCanQueue(view)
                    : view != null && view.optBoolean("ready"));
        }
        return ready;
    }

    private static JSONObject answerOf(JSONObject data, String pane) {
        JSONObject view = paneOf(data, pane);
        return view == null ? null : view.optJSONObject("answer");
    }

    private boolean composerStop() {
        List<String> listed = paneNames(snapshot);
        Map<String, Boolean> ready = readyPanes(snapshot);
        Map<String, Boolean> blocking = new HashMap<>();
        for (String pane : listed) blocking.put(pane, blockingOpen(pane, answerOf(snapshot, pane)));
        return laneSelection.composerStop(shownPanes(), listed, ready, blocking,
                computerLinkLive(snapshot));
    }

    /**
     * Lane cards actually mounted that the current snapshot still lists. On the cover that is
     * the one picked card (kept through the scroll grace period), not the full paneOrder.
     */
    private List<String> shownPanes() {
        return ShownLanes.of(mountedPanes, paneNames(snapshot));
    }

    private static Map<String, String> answerField(JSONObject data, List<String> panes,
                                                   String field) {
        Map<String, String> values = new HashMap<>();
        for (String pane : panes) {
            JSONObject work = answerOf(data, pane);
            if (work != null) values.put(pane, work.optString(field));
        }
        return values;
    }

    private boolean anyReadyPane(boolean computerConnected) {
        return !LaneSelection.participatingPanes(
                laneSelection.eligible(paneNames(snapshot), readyPanes(snapshot)),
                computerConnected).isEmpty();
    }

    private static boolean progressing(JSONObject answer) {
        if (answer == null) return false;
        String state = answer.optString("state");
        return "queued".equals(state) || "waiting".equals(state)
                || "loading".equals(state) || "answering".equals(state);
    }

    /**
     * When this answer's latest state really happened on the elapsed clock: the service's
     * finish stamp for a final answer the app saw late, otherwise now. Pause timing and the
     * lane duration both use it, so a pause closed late cannot eat the duration.
     */
    private long observedAt(JSONObject answer) {
        long now = SystemClock.elapsedRealtime();
        String state = answer.optString("state");
        Long started = answerStarts.get(answer.optString("id"));
        if (started == null || !("done".equals(state) || "failed".equals(state)
                || "cancelled".equals(state))) return now;
        return AnswerFinish.elapsedAt(now, System.currentTimeMillis(),
                answer.optLong("ended_ms", 0), started);
    }

    private static boolean open(JSONObject answer) {
        return progressing(answer) || (answer != null && "paused".equals(answer.optString("state")));
    }

    private boolean awaitingAnswerId() {
        for (String pane : LaneSelection.participatingPanes(latestRequestedPanes,
                computerLinkLive(snapshot))) {
            if (!latestRequestIds.containsKey(pane) && !missingIdExpired(pane)) return true;
        }
        return false;
    }

    private boolean missingIdExpired(String pane) {
        if (!latestRequestedPanes.contains(pane) || latestRequestIds.containsKey(pane)) {
            return false;
        }
        JSONObject answer = answerOf(snapshot, pane);
        long now = SystemClock.elapsedRealtime();
        if (open(answer) && answer.optString("id").isEmpty()) {
            return !askRecovery.blocksOpen(pane, true, "",
                    answer.optString("question"), answer.optDouble("asked", 0), now);
        }
        long age = now - latestRequestAtElapsedMs;
        return latestRequestAtElapsedMs <= 0 || age < 0
                || age >= AskRecoveryPolicy.ID_WAIT_MS;
    }

    private int missingAnswerMessage(List<String> missing) {
        return RetryControls.missingAnswerMessage(
                laneSelection.selected(paneNames(snapshot), readyPanes(snapshot)), missing);
    }

    private void showAskError() {
        String problem = answerProblem();
        if (!problem.isEmpty()) error.setText(problem);
    }

    private boolean blockingOpen(String pane, JSONObject answer) {
        return askRecovery.blocksOpen(pane, open(answer),
                answer == null ? "" : answer.optString("id"),
                answer == null ? "" : answer.optString("question"),
                answer == null ? 0 : answer.optDouble("asked", 0),
                SystemClock.elapsedRealtime());
    }

    private void setOffline(boolean value) {
        if (offline == value) return;
        offline = value;
        if (frontScoreboard != null) frontScoreboard.setOffline(value);
        if (value && busSpine != null) {
            busSpine.removeCallbacks(busFrame);
            busFramePosted = false;
        }
        refreshBusSpine();
    }

    private void showWaiting() {
        setOffline(false);
        setMainStatus(getString(R.string.connecting));
        for (PaneViews pane : paneViews.values()) {
            setLaneState(pane.state, pane.card, getString(R.string.checking));
            setPlainAnswer(pane.answer, getString(R.string.empty_answer));
            setLiveSpeed(pane, "");
        }
        updateCompactLaneStatus();
        hidePairingUi();
        applyComposerState();
        setIfChanged(error, "");
        renderLinkBanner(false, hasVisiblePcWork());
        retry.setVisibility(View.GONE);
        updateButtons();
    }

    private void showOffline(Exception failure) {
        setOffline(true);
        updateNoSelectionCard();
        stopWaitingForId = false;
        boolean pcPaused = Boolean.FALSE.equals(cableConnected) && hasVisiblePcWork();
        setMainStatus(getString(R.string.phone_unreachable));
        updateModelSelectionRows();
        if (infoDialog != null && infoDialog.isShowing()) {
            setInfoPcStatus(infoDialog, Connection.UNKNOWN);
            updateInfoModelRows(infoDialog);
            infoDialog.findViewById(R.id.info_forget_pc).setVisibility(View.GONE);
        }
        hidePairingUi();
        applyComposerState();
        if (snapshot == null) {
            for (PaneViews pane : paneViews.values()) {
                setLaneState(pane.state, pane.card, getString(R.string.checking));
                setPlainAnswer(pane.answer, getString(R.string.empty_answer));
                setLiveSpeed(pane, "");
            }
        } else {
            for (PaneViews pane : paneViews.values()) {
                if (pcPaused && PaneKeys.pc(pane.pane)
                        && (open(answerOf(snapshot, pane.pane))
                        || isPausedDateline(pane))) {
                    setWaitingLayout(pane, false);
                    setLaneState(pane.state, pane.card, pcWords(R.string.gpu_paused));
                } else {
                    setLaneState(pane.state, pane.card, getString(R.string.stale_snapshot));
                }
                setLiveSpeed(pane, "");
            }
        }
        updateCompactLaneStatus();
        setIfChanged(error, getString(failure instanceof AiClient.ApiException
                && ((AiClient.ApiException) failure).status == 404 ? R.string.ai_unavailable
                : phoneStartupDetail != 0 ? phoneStartupDetail : R.string.phone_unreachable_detail));
        renderLinkBanner(false, hasVisiblePcWork());
        applyErrorView();
        updateButtons();
        followUpConnectionChecked = true;
        deliverFollowUpPack();
    }

    private void showSnapshot(JSONObject data) {
        showSnapshot(data, null);
    }

    private void showSnapshot(JSONObject data, PostureContinuity continuity) {
        if (continuity == null) {
            phoneStartupDetail = 0;
            setOffline(false);
            awaitingReplugSnapshot = false;
        }
        if (pendingAsk == null && !SEND_LANE.busy()) askRecovery.syncUnknownMarker(
                getPreferences(MODE_PRIVATE).getBoolean(PREF_UNRESOLVED_ASK, false));
        if (data.optBoolean("locked")) {
            pendingExpandedReader = null;
            snapshot = null;
            updateNoSelectionCard();
            stopWaitingForId = false;
            updateModelSelectionRows();
            latestQuestion = "";
            revealSubmittedQuestion = false;
            lastSubmittedQuestion = "";
            latestAskedSeconds = 0;
            questionStartedAtMs = 0;
            overallElapsedMs = -1;
            clearLatestRequest();
            answerStarts.clear();
            answerDurations.clear();
            answerFinishedAt.clear();
            answerTiming.clear();
            setIfChanged(question, "");
            question.setVisibility(View.GONE);
            clearNewspaperContent();
            hidePairingUi();
            applyComposerState();
            setMainStatus(getString(R.string.phone_locked));
            if (infoDialog != null && infoDialog.isShowing()) {
                updateInfoPcRows(infoDialog, null, pcConnection(null));
                updateInfoModelRows(infoDialog);
            }
            for (PaneViews pane : paneViews.values()) {
                setLaneState(pane.state, pane.card, getString(R.string.phone_locked));
                updateExpanded(pane);
            }
            setIfChanged(error, "");
            renderLinkBanner(false, false);
            updateButtons();
            if (continuity == null) {
                followUpConnectionChecked = true;
                deliverFollowUpPack();
            }
            return;
        }
        JSONObject phone = data.optJSONObject("phone");
        JSONObject gpu = data.optJSONObject("gpu");
        if (phone == null || gpu == null) {
            reachable = false;
            snapshot = null;
            stopWaitingForId = false;
            showOffline(new IOException("missing panes"));
            return;
        }
        snapshot = data;
        laneSelection.rememberComputerExtras(paneNames(data));
        if (pendingAsk == null && askRecovery.unknownUncertain()) {
            long since = getPreferences(MODE_PRIVATE).getLong(PREF_UNRESOLVED_ASK_AT, 0);
            if (askRecovery.expiredUnknown(System.currentTimeMillis(), since)) {
                clearAskRecovery();
            }
        }
        for (String pane : new String[]{"phone", "gpu", "m1", "m2", "m3", "m4",
                "g1", "g2", "g3"}) {
            JSONObject work = answerOf(data, pane);
            askRecovery.blocksOpen(pane, open(work),
                    work == null ? "" : work.optString("id"),
                    work == null ? "" : work.optString("question"),
                    work == null ? 0 : work.optDouble("asked", 0),
                    SystemClock.elapsedRealtime());
        }
        reconcileUncertain(data);
        setIfChanged(error, draftSendNotice() == R.string.compose_not_sent
                ? getString(R.string.compose_not_sent) : "");
        JSONObject link = gpu.optJSONObject("link");
        JSONObject pc = link == null ? null : link.optJSONObject("pc");
        String label = pcLabel(gpu);
        observeComputer(LeadModelByline.namedComputer(label) ? label : "", link, pc);
        syncModelViews(data);
        long[] heartbeats = PcHeartbeat.afterSnapshot(pc != null,
                pc != null && pc.optBoolean("live"), gpu.optBoolean("ready"),
                SystemClock.elapsedRealtime(), lastPcLiveAtMs, lastGoodPcAtMs);
        lastPcLiveAtMs = heartbeats[0];
        lastGoodPcAtMs = heartbeats[1];
        renderPairing(link);
        JSONObject phoneWork = phone.optJSONObject("answer");
        JSONObject gpuWork = gpu.optJSONObject("answer");
        pausedAfterFreshSnapshot = false;
        for (String pane : paneNames(data)) {
            if (!PaneKeys.pc(pane)) continue;
            JSONObject work = answerOf(data, pane);
            if (work != null) answerTiming.observe(pane, work.optString("state"),
                    work.optString("id"), cableConnected, observedAt(work));
            if (work == null || !"paused".equals(work.optString("state"))) continue;
            pausedAfterFreshSnapshot = true;
        }
        latestAskedSeconds = 0;
        for (String pane : paneNames(data)) {
            JSONObject work = answerOf(data, pane);
            latestAskedSeconds = Math.max(latestAskedSeconds,
                    work == null ? 0 : work.optDouble("asked", 0));
        }
        reconcileLatestRequest(data);
        recordTurnCompletions(data);
        pruneTiming(data);
        if (!displayPinned) syncModelViews(data);
        showAskError();
        setIfChanged(error, pairingFailure.errorLine(answerProblem()));
        String previousQuestion = latestQuestion;
        latestQuestion = latestRequestedPanes.isEmpty()
                ? chooseQuestion(data) : lastSubmittedQuestion;
        if (continuity != null) latestQuestion = continuity.question;
        else if (latestFollowUp == null || !latestFollowUp.matches(latestQuestion)) {
            latestQuestion = FollowUpPolicy.originalQuestion(latestQuestion, lastSubmittedQuestion);
        }
        boolean revealQuestion = false;
        if (TextUtils.isEmpty(latestQuestion)) {
            revealSubmittedQuestion = false;
            setIfChanged(question, "");
            question.setVisibility(View.GONE);
        } else {
            boolean changed = setQuestionHeadline(
                    question, getString(R.string.you_asked, typedQuestion(latestQuestion)));
            revealQuestion = changed || revealSubmittedQuestion;
            revealSubmittedQuestion = false;
            setVisibilityIfNeeded(question, FormFactorLayoutPolicy.flipLedgerCover(panel)
                    ? View.GONE : View.VISIBLE);
            if (!displayPinned) {
                displayedPanes.clear();
                displayedPanes.addAll(paneOrder);
                displayPinned = true;
            }
        }
        boolean newCoverQuestion = CoverScreenPolicy.showNewQuestion(
                coverMode, foldRestored, previousQuestion, latestQuestion, revealCoverRun);
        revealCoverRun = false;
        if (newCoverQuestion) {
            coverExcerptPane = "";
        }
        boolean shouldRevealCoverQuestion = continuity == null
                && (revealQuestion || newCoverQuestion);
        flipCoverUpdateGate.applySnapshot(() -> {
            renderAnswers(!newCoverQuestion);
            updateModelSelectionRows();
            updateLaneRetry(data);
            restoreExpandedReader();
            if (shouldRevealCoverQuestion) revealCoverQuestion();
            archiveQuestion(false);
            restoreFailedDraftIfUntouched();
            renderStatus();
        }, this::updateButtons, () -> {
            if (flipCoverPanel != null) {
                updateFlipCoverLedger(ScoreboardLedger.rows(timingLanes == null
                        ? Collections.emptyList() : timingLanes, true));
            }
        });
        if (continuity == null) {
            followUpConnectionChecked = true;
            deliverFollowUpPack();
        }
    }

    private String answerProblem() {
        if (askRecovery.unresolved()) return getString(R.string.answer_ack_uncertain);
        List<String> missing = new ArrayList<>();
        for (String pane : LaneSelection.participatingPanes(latestRequestedPanes,
                computerLinkLive(snapshot))) {
            if (missingIdExpired(pane)) missing.add(pane);
        }
        return missing.isEmpty() ? "" : getString(missingAnswerMessage(missing));
    }

    private static Map<String, AskRecoveryPolicy.Answer> askAnswers(
            JSONObject data, JSONArray requested) {
        Map<String, AskRecoveryPolicy.Answer> answers = new HashMap<>();
        for (int i = 0; requested != null && i < requested.length(); i++) {
            String pane = requested.optString(i);
            JSONObject work = answerOf(data, pane);
            answers.put(pane, new AskRecoveryPolicy.Answer(
                    work == null ? "" : work.optString("id"),
                    work == null ? "" : work.optString("question"),
                    work == null ? 0 : work.optDouble("asked", 0),
                    work == null ? "" : work.optString("state"),
                    work == null ? "" : work.optString("request_id", "")));
        }
        return answers;
    }

    private void reconcileUncertain(JSONObject data) {
        if (pendingAsk == null || !askRecovery.unresolved()) return;
        AskRecoveryPolicy.Decision decision = askRecovery.beforeAsk(
                pendingAsk.retrying ? AskRecoveryPolicy.AskKind.RETRY
                        : AskRecoveryPolicy.AskKind.SEND,
                askAnswers(data, pendingAsk.requested), true);
        if (decision.next == AskRecoveryPolicy.Next.HOLD
                && askRecovery.expiredWithoutStart(askAnswers(data, pendingAsk.requested), true,
                        SystemClock.elapsedRealtime(), pendingAsk.startedAtMs,
                        System.currentTimeMillis(), pendingAsk.submittedAtWallMs)) {
            boolean retained = sendState.rememberUnconfirmed(draftSendToken, pendingAskToken,
                    draftRevision, pendingAsk.draftRevision, pendingAsk.draft,
                    prompt.getText().toString());
            clearAskRecovery();
            if (retained && visible && !quitting && composeFocus.editing()) {
                setFocusSendError(getString(R.string.compose_send_unconfirmed),
                        sendState.takeUnconfirmedAnnouncement());
            }
            return;
        }
        if (decision.next != AskRecoveryPolicy.Next.BIND) return;
        if (!pendingAsk.bound) {
            String acceptedQuestion = acceptedQuestion(data, pendingAsk);
            lastSubmittedQuestion = acceptedQuestion;
            rememberStarts(data, pendingAsk, acceptedQuestion, new HashSet<>(decision.advancedPanes));
            pendingAsk.bound = true;
            clearDraftIfUntouched(pendingAskToken, pendingAsk.draft, pendingAsk.draftRevision);
        } else {
            boolean changed = AskRecoveryPolicy.bindAdvanced(latestRequestIds, answerStarts,
                    askAnswers(data, pendingAsk.requested), decision.advancedPanes,
                    pendingAsk.startedAtMs);
            if (changed) {
                Map<String, String> bound = new HashMap<>(latestRequestIds);
                bound.keySet().retainAll(decision.advancedPanes);
                bindTurnAnswers(bound);
                saveLatestRequest();
            }
        }
        if (decision.complete) {
            clearAskRecovery();
        }
    }

    private void clearAskRecovery() {
        if (retainedUncertainAsk == pendingAsk) {
            retainedUncertainAsk = null;
            retainedUncertainToken = retainedUncertainOwner = 0;
        }
        pendingAsk = null;
        if (draftSendToken == pendingAskToken) draftSendToken = 0;
        pendingAskToken = 0;
        askRecovery.resolve();
        ASK_MARKER_OWNER.reset();
        getPreferences(MODE_PRIVATE).edit()
                .putBoolean(PREF_UNRESOLVED_ASK, false).remove(PREF_ASK_BASELINE)
                .remove(PREF_UNRESOLVED_ASK_AT).apply();
    }

    private static String acceptedQuestion(JSONObject data, PendingAsk submitted) {
        String requestId = submitted.attempt.requestId;
        if (!requestId.isEmpty()) {
            for (int i = 0; i < submitted.requested.length(); i++) {
                JSONObject answer = answerOf(data, submitted.requested.optString(i));
                if (answer != null && requestId.equals(answer.optString("request_id", ""))) {
                    String question = answer.optString("question", "");
                    if (!question.isEmpty()) return question;
                }
            }
        }
        return submitted.question;
    }

    private static boolean confirmsIdentity(JSONObject data, PendingAsk submitted) {
        if (submitted.attempt.requestId.isEmpty()) return true;
        AskRecoveryPolicy check = new AskRecoveryPolicy();
        check.markUncertain(submitted.attempt);
        return check.beforeAsk(submitted.retrying ? AskRecoveryPolicy.AskKind.RETRY
                        : AskRecoveryPolicy.AskKind.SEND,
                askAnswers(data, submitted.requested), true).complete;
    }

    private void resetAskTracking() {
        if (!askRecovery.unresolved() || isBusy() || quitting) return;
        askRecovery.resetLocal();
        retainedUncertainAsk = null;
        retainedUncertainToken = retainedUncertainOwner = 0;
        pendingAsk = null;
        pendingAskToken = 0;
        draftSendToken = 0;
        ASK_MARKER_OWNER.reset();
        getPreferences(MODE_PRIVATE).edit()
                .putBoolean(PREF_UNRESOLVED_ASK, false).remove(PREF_ASK_BASELINE)
                .remove(PREF_UNRESOLVED_ASK_AT).apply();
        clearLatestRequest();
        answerStarts.clear();
        answerDurations.clear();
        answerFinishedAt.clear();
        answerTiming.clear();
        setIfChanged(error, "");
        if (snapshot != null) showSnapshot(snapshot);
        else updateButtons();
    }

    private String chooseQuestion(JSONObject data) {
        String selected = "";
        double newest = Double.NEGATIVE_INFINITY;
        for (String pane : paneNames(data)) {
            JSONObject work = answerOf(data, pane);
            if (work == null) continue;
            String candidate = work.optString("question");
            if (candidate.isEmpty()) continue;
            double asked = work.optDouble("asked", 0);
            if (asked > newest || asked == newest && (candidate.equals(lastSubmittedQuestion)
                    || !selected.equals(lastSubmittedQuestion) && candidate.equals(latestQuestion))) {
                selected = candidate;
                newest = asked;
            }
        }
        return selected;
    }

    private void syncModelViews(JSONObject data) {
        for (String pane : paneNames(data)) {
            if (!PaneKeys.extra(pane)) continue;
            if (!paneViews.containsKey(pane)) paneViews.put(pane, createExtraArticle(pane));
        }
        List<String> available = paneNames(data);
        List<String> chosen = displayPinned && !displayedPanes.isEmpty()
                ? displayedPanes : PcPausePolicy.visiblePanes(paneOrder,
                laneSelection.selected(available, readyPanes(data)), cableConnected);
        List<String> desired = new ArrayList<>();
        if (chosen.contains("gpu")) desired.add("gpu");
        if (chosen.contains("phone")) desired.add("phone");
        for (String pane : available) {
            if (!chosen.contains(pane) || !PaneKeys.extra(pane)) continue;
            desired.add(pane);
        }
        for (String pane : chosen) {
            if (!PaneKeys.extra(pane) || desired.contains(pane)) continue;
            JSONObject model = paneOf(data, pane);
            if (PhoneModelGate.hidden(model == null ? pane : model.optString("label"),
                    model == null ? "" : model.optString("model"),
                    model == null ? "" : model.optString("id"),
                    model == null ? "" : model.optString("maker"))) continue;
            if (!paneViews.containsKey(pane)) paneViews.put(pane, createExtraArticle(pane));
            desired.add(pane);
        }
        if (!desired.equals(paneOrder)) {
            paneOrder.clear();
            paneOrder.addAll(desired);
            arrangeArticles();
        }
        nameGpuLane(paneViews.get("gpu"), data.optJSONObject("gpu"));
        namePhoneLane(paneViews.get("phone"), data.optJSONObject("phone"));
        for (String pane : available) {
            if (!PaneKeys.extra(pane)) continue;
            JSONObject model = paneOf(data, pane);
            PaneViews view = paneViews.get(pane);
            nameExtraLane(view, pane, model);
        }
        updateCompactLaneStatus();
        updateNoSelectionCard();
    }

    private String leadReportedModel(JSONObject gpu) {
        JSONObject answer = gpu == null ? null : gpu.optJSONObject("answer");
        return LeadModelByline.reportedModel(textField(gpu, "lead_label"),
                textField(answer, "model"), answerShown("gpu", answer));
    }

    private static String pairedComputerLabel(JSONObject gpu) {
        JSONObject link = gpu == null ? null : gpu.optJSONObject("link");
        String label = computerLabel(link == null ? null : link.optJSONObject("pc"));
        return label.isEmpty() ? computerLabel(link == null ? null
                : link.optJSONObject("pending")) : label;
    }

    private String leadComputer(JSONObject gpu) {
        JSONObject answer = gpu == null ? null : gpu.optJSONObject("answer");
        if (answerShown("gpu", answer)) {
            String where = textField(answer, "where");
            if (LeadModelByline.namedComputer(where)) return where;
        }
        String paired = pairedComputerLabel(gpu);
        if (!paired.isEmpty()) return paired;
        String where = textField(gpu, "where");
        return LeadModelByline.namedComputer(where) ? where : "";
    }

    private String leadTitle(JSONObject gpu) {
        return LeadModelByline.title(leadComputer(gpu), leadReportedModel(gpu),
                ComputerWords.title(ComputerWords.current()));
    }

    private void nameGpuLane(PaneViews view, JSONObject gpu) {
        if (view == null) return;
        String model = leadReportedModel(gpu);
        view.modelLabel = leadTitle(gpu);
        setIfChanged(view.heading, view.modelLabel);
        setIfChanged(view.byline, LeadModelByline.text(leadComputer(gpu), model,
                pcWords(R.string.pc)));
    }

    /**
     * Heading and byline of an extra lane: the model that wrote the answer the card shows, else
     * the slot's current model. renderAnswers calls this again once the request and question state
     * for the snapshot are final, so its result is what is drawn.
     */
    private void nameExtraLane(PaneViews view, String pane, JSONObject model) {
        if (view == null) return;
        String slotLabel = ModelDisplay.firstNonBlank(textField(model, "label"),
                textField(model, "model"));
        if (slotLabel.isEmpty()) slotLabel = PaneKeys.fallbackLabel(pane);
        // Only an answer the card actually shows names it; a hidden older answer must not.
        String answered = answerShown(pane, model == null ? null : model.optJSONObject("answer"))
                ? answeredModel(model) : "";
        String label = AnsweredModel.label(slotLabel, answered);
        String namedModel = answered.isEmpty() ? slotLabel : answered;
        String maker = ModelMaker.maker(AnsweredModel.maker(slotLabel,
                textField(model, "maker"), answered),
                namedModel);
        String where = PaneKeys.shownWhere(pane, textField(model, "where"));
        view.modelLabel = label;
        setIfChanged(view.heading, view.modelLabel);
        setIfChanged(view.byline, ModelMaker.details("", maker, where));
    }

    /** Name the lead phone card from its shown answer or current model, never a hidden old answer. */
    private void namePhoneLane(PaneViews view, JSONObject phone) {
        if (view == null) return;
        JSONObject answer = phone == null ? null : phone.optJSONObject("answer");
        String reported = phone == null || phone.isNull("model") ? "" : phone.optString("model", "");
        String answered = answer == null || answer.isNull("model") ? "" : answer.optString("model", "").trim();
        // An answer the card hides must not name the card; the service's model then reads as
        // that answer's, so fall back to the place alone rather than show a stale model.
        String where = phone == null || phone.isNull("where") ? "" : phone.optString("where", "");
        boolean shown = answer != null && answerShown("phone", answer);
        view.modelLabel = PhoneByline.titleForCard(reported, answered,
                answer != null, shown, getString(R.string.phone_heading));
        setIfChanged(view.heading, view.modelLabel);
        setIfChanged(view.byline, PhoneByline.forCard(reported, answered, answer != null,
                shown, PaneKeys.shownWhere("phone", where)));
    }

    private void pruneTiming(JSONObject data) {
        Set<String> kept = new HashSet<>(latestRequestIds.values());
        for (String pane : paneNames(data)) {
            JSONObject answer = answerOf(data, pane);
            if (answer != null) kept.add(answer.optString("id"));
        }
        boolean changed = answerStarts.keySet().retainAll(kept);
        changed |= answerDurations.keySet().retainAll(kept);
        changed |= answerFinishedAt.keySet().retainAll(kept);
        changed |= answerTiming.retainAnswers(kept);
        if (changed) saveLatestRequest();
    }

    private void reconcileLatestRequest(JSONObject data) {
        if (latestRequestedPanes.isEmpty()) return;
        Set<String> allowedUncertainIds = null;
        if (pendingAsk != null && askRecovery.unresolved()) {
            AskRecoveryPolicy.Decision decision = askRecovery.beforeAsk(
                    pendingAsk.retrying ? AskRecoveryPolicy.AskKind.RETRY
                            : AskRecoveryPolicy.AskKind.SEND,
                    askAnswers(data, pendingAsk.requested), true);
            allowedUncertainIds = new HashSet<>(decision.advancedPanes);
        }
        boolean changed = false;
        boolean matched = false;
        Map<String, String> bound = new HashMap<>();
        double matchedAsked = 0;
        double oldestReplacement = Double.POSITIVE_INFINITY;
        String replacementRequest = null;
        String replacementQuestion = "";
        for (String pane : latestRequestedPanes) {
            JSONObject answer = answerOf(data, pane);
            if (answer == null) {
                oldestReplacement = 0;
                continue;
            }
            String id = answer.optString("id");
            String expected = latestRequestIds.get(pane);
            double replacement = expected == null || id.isEmpty()
                    || id.equals(previousAnswerIds.get(pane)) ? 0 : answer.optDouble("asked", 0);
            oldestReplacement = Math.min(oldestReplacement, replacement);
            String request = answer.optString("request_id", "");
            if (replacementRequest == null) {
                replacementRequest = request;
                replacementQuestion = answer.optString("question");
            } else if (!replacementRequest.equals(request)) {
                replacementRequest = "";
            }
            if (expected == null && !id.isEmpty()
                    && (allowedUncertainIds == null || allowedUncertainIds.contains(pane))
                    && !id.equals(previousAnswerIds.get(pane))
                    && AskPayload.matchesQuestion(lastSubmittedQuestion, answer.optString("question"))) {
                latestRequestIds.put(pane, id);
                bound.put(pane, id);
                if (questionStartedAtMs > 0) answerStarts.put(id, questionStartedAtMs);
                expected = id;
                changed = true;
            }
            if (expected != null && !id.isEmpty() && !id.equals(expected)
                    && expected.equals(retriedPreviousIds.get(pane))
                    && answer.optString("question").equals(laneRetryRebind.get(pane))) {
                // A lane Retry whose reply was lost still reached the phone: follow the new answer.
                laneRetryRebind.remove(pane);
                latestRequestIds.put(pane, id);
                bound.put(pane, id);
                long now = SystemClock.elapsedRealtime();
                Long started = laneRetryStarts.remove(pane);
                answerStarts.put(id, started != null ? started : AnswerStarts.fromWallSeconds(
                        answer.optLong("asked", 0), System.currentTimeMillis(), now));
                laneHealth.markRetried(pane);
                archivedIssueId = "";
                expected = id;
                changed = true;
            }
            if (id.equals(expected)) {
                matched = true;
                matchedAsked = Math.max(matchedAsked, answer.optDouble("asked", 0));
                if (lastSubmittedQuestion.isEmpty()) {
                    lastSubmittedQuestion = answer.optString("question");
                    bound.put(pane, id);
                    changed = true;
                }
            }
        }
        if (changed) {
            bindTurnAnswers(bound);
            saveLatestRequest();
        }
        // A newer request from another client supersedes the remembered submission.
        boolean missingId = false;
        for (String pane : latestRequestedPanes) {
            if (!latestRequestIds.containsKey(pane)) missingId = true;
        }
        if (missingId) return;
        boolean identified = replacementRequest != null && !replacementRequest.isEmpty();
        if (!matched && laneRetryRebind.isEmpty() && !askRecovery.unresolved()
                && RequestReplacement.allNewer(oldestReplacement, latestRequestAtWallMs, identified)) {
            clearLatestRequest();
            if (identified) lastSubmittedQuestion = replacementQuestion;
        } else if (matched && latestAskedSeconds > matchedAsked + 1) {
            clearLatestRequest();
        }
    }

    private void restoreLatestIds() {
        SharedPreferences preferences = getPreferences(MODE_PRIVATE);
        for (String pane : new String[]{"phone", "gpu", "m1", "m2", "m3", "m4",
                "g1", "g2", "g3"}) {
            String id = preferences.getString(PaneKeys.pref(pane, "latest_id"), "");
            if (id != null && !id.isEmpty()) latestRequestIds.put(pane, id);
            if (preferences.getBoolean(PaneKeys.pref(pane, "requested"),
                    latestRequestIds.containsKey(pane))) latestRequestedPanes.add(pane);
            previousAnswerIds.put(pane,
                    preferences.getString(PaneKeys.pref(pane, "previous_id"), ""));
            String retriedId = preferences.getString(PaneKeys.pref(pane, "retry_previous_id"), null);
            if (retriedId != null && latestRequestedPanes.contains(pane)) {
                retriedPreviousIds.put(pane, retriedId);
                String retryQuestion = preferences.getString(PaneKeys.pref(pane, "retry_question"), null);
                if (retriedId.equals(id) && retryQuestion != null) {
                    laneRetryRebind.put(pane, retryQuestion);
                }
            }
        }
        Map<String, Long> retryStarts = new HashMap<>();
        for (String pane : laneRetryRebind.keySet()) {
            retryStarts.put(pane, preferences.getLong(PaneKeys.pref(pane, "retry_started_at"), 0));
        }
        laneRetryStarts.putAll(AnswerStarts.sameBoot(retryStarts,
                preferences.getInt("retry_starts_boot", -1), bootCount(), SystemClock.elapsedRealtime()));
        latestNotebookId = preferences.getString("latest_notebook_id", NotebookMigration.DEFAULT_NOTEBOOK_ID);
        latestFollowUpId = preferences.getString("latest_follow_up_id", "");
        latestFollowUp = readFollowUp(preferences, "latest_follow_up", latestFollowUpId);
        lastSubmittedQuestion = preferences.getString("latest_question", "");
        if (latestFollowUp == null || !latestFollowUp.matches(lastSubmittedQuestion)) {
            lastSubmittedQuestion = FollowUpPolicy.originalQuestion("", lastSubmittedQuestion);
            if (FollowUpPolicy.bareFollowUp(lastSubmittedQuestion)) lastSubmittedQuestion = "";
        }
        latestRequestAtWallMs = preferences.getLong("latest_request_at", 0);
        if (!lastSubmittedQuestion.isEmpty()) bindTurnAnswers(latestRequestIds);
        long started = preferences.getLong("question_started_at", 0);
        if (started > 0 && started <= SystemClock.elapsedRealtime()) {
            questionStartedAtMs = started;
        }
        overallElapsedMs = preferences.getLong("overall_elapsed_ms", -1);
        loadTimingMap(preferences.getString("answer_durations", ""), answerDurations);
        // Start stamps are elapsedRealtime: keep only ones from this boot, so an activity
        // recreated mid-question (fold, unfold, rotation, Termux in front) still times its lanes.
        Map<String, Long> savedStarts = new HashMap<>();
        loadTimingMap(preferences.getString("answer_starts", ""), savedStarts);
        Map<String, Long> restoredStarts = AnswerStarts.onlyFollowed(AnswerStarts.sameBoot(savedStarts,
                preferences.getInt("answer_starts_boot", -1), bootCount(),
                SystemClock.elapsedRealtime()), latestRequestIds.values());
        for (Map.Entry<String, Long> entry : restoredStarts.entrySet()) {
            answerStarts.putIfAbsent(entry.getKey(), entry.getValue());
        }
        loadTimingMap(preferences.getString("answer_finished_at", ""), answerFinishedAt);
        java.util.Map<String, Long> pauseTotals = new HashMap<>();
        java.util.Map<String, Long> pauseStarts = new HashMap<>();
        loadTimingMap(preferences.getString("answer_pause_ms", ""), pauseTotals);
        loadTimingMap(preferences.getString("answer_pause_started_at", ""), pauseStarts);
        java.util.Set<String> interruptedIds = new HashSet<>();
        String interruptedRaw = preferences.getString("answer_interrupted_ids", "");
        if (interruptedRaw != null && !interruptedRaw.isEmpty()) {
            for (String id : interruptedRaw.split("\n")) {
                if (!id.isEmpty()) interruptedIds.add(id);
            }
        }
        answerTiming.restore(interruptedIds, pauseTotals, pauseStarts);
        if (!latestRequestedPanes.isEmpty()) {
            latestRequestAtElapsedMs = SystemClock.elapsedRealtime();
        }
        if (!latestRequestedPanes.isEmpty()) {
            displayedPanes.addAll(latestRequestedPanes);
            displayPinned = true;
        }
    }

    /** Settings.Global.BOOT_COUNT, or -1 when unavailable (restored starts are then dropped). */
    private int bootCount() {
        try {
            return android.provider.Settings.Global.getInt(getContentResolver(),
                    android.provider.Settings.Global.BOOT_COUNT, -1);
        } catch (RuntimeException ignored) {
            return -1;
        }
    }

    private long packageUpdatedAtMs() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).lastUpdateTime;
        } catch (android.content.pm.PackageManager.NameNotFoundException | RuntimeException unavailable) {
            return 0;
        }
    }

    private void restoreSavedAttempt(SharedPreferences preferences) {
        if (!preferences.getBoolean(PREF_UNRESOLVED_ASK, false)) {
            pendingAsk = null;
            askRecovery.syncUnknownMarker(false);
            return;
        }
        if (preferences.getLong(PREF_UNRESOLVED_ASK_AT, 0) <= 0) {
            preferences.edit().putLong(PREF_UNRESOLVED_ASK_AT,
                    System.currentTimeMillis()).apply();
        }
        try {
            AskRecoveryRecord record = AskRecoveryRecord.decode(
                    preferences.getString(PREF_ASK_BASELINE, null));
            if (!record.matchesInstallation(packageUpdatedAtMs())) {
                throw new IOException("Recovery baseline predates this installation");
            }
            pendingAsk = PendingAsk.fromRecord(record, bootCount());
            pendingAskToken = 0;
            askRecovery.markUncertain(pendingAsk.attempt);
            retainedUncertainAsk = pendingAsk;
            retainedUncertainToken = 0;
            retainedUncertainOwner = ASK_MARKER_OWNER.admitted();
        } catch (IOException | JSONException | RuntimeException invalid) {
            pendingAsk = null;
            askRecovery.restoreUnknownUncertain();
        }
    }

    private static void loadTimingMap(String raw, Map<String, Long> into) {
        if (raw == null || raw.isEmpty()) return;
        try {
            JSONObject values = new JSONObject(raw);
            java.util.Iterator<String> keys = values.keys();
            while (keys.hasNext()) {
                String id = keys.next();
                if (!id.isEmpty()) into.put(id, values.optLong(id));
            }
        } catch (JSONException ignored) {
            // Ignore a corrupt timing cache; the timing card will show unmeasured.
        }
    }

    private String typedQuestion(String wire) {
        return latestFollowUp == null ? wire : latestFollowUp.display(wire);
    }

    private String latestParentId() {
        return latestFollowUp != null && latestFollowUp.matches(lastSubmittedQuestion)
                ? latestFollowUp.parentId() : "";
    }

    private TurnMemory openTurnMemory() {
        if (turnMemory == null) {
            try {
                StaticEmbedder embedder = StaticEmbedder.load(getAssets()::open);
                turnMemory = new TurnMemory(new File(getFilesDir(), "turns"), historyStore.list(), embedder);
            } catch (IOException failure) {
                android.util.Log.w("TurnMemory", "Could not open turn memory");
            }
        }
        return turnMemory;
    }

    private void writeTurnMemory(TurnMemory.Write write) {
        TURN_MEMORY_IO.execute(() -> {
            TurnMemory memory = openTurnMemory();
            if (memory == null) return;
            try {
                write.apply(memory);
            } catch (IOException failure) {
                android.util.Log.w("TurnMemory", "Could not update turn memory");
            }
        });
    }

    private DebouncedSearch.Scheduler searchScheduler() {
        return new DebouncedSearch.Scheduler() {
            @Override public void schedule(Runnable task, long delayMs) {
                handler.postDelayed(task, delayMs);
            }
            @Override public void cancel(Runnable task) {
                handler.removeCallbacks(task);
            }
        };
    }

    private void syncNotesToTurnMemory() {
        NotebookStore store = notebookStore;
        if (store == null) return;
        String pendingDeleteId = noteUndoQueue.value() == null ? "" : noteUndoQueue.value().id;
        writeTurnMemory(memory -> memory.rebuildNotes(
                SearchPresenter.visibleNoteDocuments(store, pendingDeleteId)));
    }

    private NotebookStore.Notebook notebookById(String id) {
        if (notebookStore == null || id == null || id.isEmpty()) return null;
        for (NotebookStore.Notebook book : notebookStore.notebooks()) {
            if (book.id.equals(id)) return book;
        }
        return null;
    }

    private void indexNoteInTurnMemory(NotebookStore.Note note) {
        indexNoteInTurnMemory(note, true);
    }

    private NotebookStore.Notebook indexNoteInTurnMemory(NotebookStore.Note note,
                                                         boolean invalidateChipRow) {
        if (note == null) return null;
        String scope = TopicEntries.notebookScope(note.notebookId);
        if (invalidateChipRow) {
            invalidateTopicScope(scope);
        } else {
            invalidateTopicGroupsCache(scope);
        }
        NotebookStore.Notebook book = notebookById(note.notebookId);
        if (book != null) writeTurnMemory(memory -> memory.upsertNote(book, note));
        return book;
    }

    private void indexNotebookNotesInTurnMemory(NotebookStore.Notebook book) {
        if (book == null || notebookStore == null) return;
        invalidateTopicScope(TopicEntries.notebookScope(book.id));
        List<NotebookStore.Note> notesInBook = NotesListRows.visible(
                notebookStore.notes(book.id), noteUndoQueue.value());
        writeTurnMemory(memory -> {
            for (NotebookStore.Note note : notesInBook) memory.upsertNote(book, note);
        });
    }

    private static List<TurnSearch.Match> fallbackHistorySearch(SearchQuery query,
                                                                List<HistoryStore.Issue> issues,
                                                                int limit) {
        TurnSearch fallback = new TurnSearch();
        List<TurnStore.Turn> turns = new ArrayList<>(issues.size());
        for (HistoryStore.Issue issue : issues) {
            Map<String, TurnStore.Lane> lanes = new LinkedHashMap<>();
            for (HistoryStore.Lane lane : issue.lanes) {
                lanes.put(lane.pane, new TurnStore.Lane(lane.state, lane.text));
            }
            turns.add(new TurnStore.Turn(issue.id, "", issue.askedAtMs, issue.question,
                    issue.notebookId, issue.parentId, lanes));
        }
        fallback.rebuild(turns);
        return fallback.search(query, TurnSearch.Scope.HISTORY, limit);
    }

    private static List<TurnSearch.Match> fallbackNoteSearch(SearchQuery query,
                                                             List<TurnSearch.NoteDocument> documents,
                                                             int limit) {
        TurnSearch fallback = new TurnSearch();
        fallback.rebuildNotes(documents);
        return fallback.search(query, TurnSearch.Scope.NOTEBOOKS, limit);
    }

    private CharSequence highlighted(SearchPresenter.HighlightedText content) {
        if (content == null) return "";
        if (content.highlights().isEmpty()) return content.text();
        SpannableString styled = new SpannableString(content.text());
        int background = parseHex(palette.ink());
        int foreground = parseHex(palette.paper());
        for (SearchPresenter.HighlightRange range : content.highlights()) {
            styled.setSpan(new BackgroundColorSpan(background),
                    range.start(), range.end(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            styled.setSpan(new ForegroundColorSpan(foreground),
                    range.start(), range.end(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return styled;
    }

    private void bindTurnAnswers(Map<String, String> ids) {
        long askedAtMs = latestRequestAtWallMs;
        if (askedAtMs <= 0 || ids.isEmpty()) return;
        String wire = lastSubmittedQuestion;
        Map<String, String> bound = new HashMap<>(ids);
        writeTurnMemory(memory -> memory.bindAnswers(askedAtMs, wire, bound));
    }

    private void recordTurnCompletions(JSONObject data) {
        Map<String, TurnMemory.Answer> finished = new LinkedHashMap<>();
        for (String pane : PaneKeys.knownPanes()) {
            JSONObject answer = answerOf(data, pane);
            if (answer == null) continue;
            TurnStore.Lane lane = TurnMemory.terminalLane(answer.optString("state"),
                    answer.optString("text"),
                    "garbled".equals(answer.optString("error", answer.optString("code"))));
            if (lane != null) finished.put(pane, new TurnMemory.Answer(answer.optString("id"),
                    answer.optString("question"), lane));
        }
        if (!finished.isEmpty()) writeTurnMemory(memory -> memory.recordCompletions(finished));
    }

    private static void writeFollowUp(SharedPreferences.Editor editor, String slot,
                                      String requestId, FollowUpSubmission data) {
        if (data == null) {
            editor.remove(slot + "_id").remove(slot + "_wire")
                    .remove(slot + "_typed").remove(slot + "_parent").remove(slot + "_submitted_wire");
        } else {
            editor.putString(slot + "_id", requestId).putString(slot + "_wire", data.wire())
                    .putString(slot + "_typed", data.typed()).putString(slot + "_parent", data.parentId())
                    .putString(slot + "_submitted_wire", data.submittedWire());
        }
    }

    private static FollowUpSubmission readFollowUp(SharedPreferences preferences, String slot,
                                                   String requestId) {
        if (!requestId.equals(preferences.getString(slot + "_id", null))) return null;
        String typed = preferences.getString(slot + "_typed", "");
        String wire = preferences.getString(slot + "_wire", "");
        return typed.isEmpty() ? null : new FollowUpSubmission(wire, typed,
                preferences.getString(slot + "_parent", ""),
                preferences.getString(slot + "_submitted_wire", wire));
    }

    private void saveLatestRequest() {
        if (isDestroyed()) return;
        SharedPreferences.Editor editor = getPreferences(MODE_PRIVATE).edit();
        for (String pane : new String[]{"phone", "gpu", "m1", "m2", "m3", "m4",
                "g1", "g2", "g3"}) {
            editor.putString(PaneKeys.pref(pane, "latest_id"),
                    latestRequestIds.getOrDefault(pane, ""));
            editor.putBoolean(PaneKeys.pref(pane, "requested"),
                    latestRequestedPanes.contains(pane));
            editor.putString(PaneKeys.pref(pane, "previous_id"),
                    previousAnswerIds.getOrDefault(pane, ""));
            editor.putString(PaneKeys.pref(pane, "retry_previous_id"), retriedPreviousIds.get(pane));
            editor.putString(PaneKeys.pref(pane, "retry_question"), laneRetryRebind.get(pane));
            editor.putLong(PaneKeys.pref(pane, "retry_started_at"), laneRetryStarts.getOrDefault(pane, 0L));
        }
        writeFollowUp(editor, "latest_follow_up", latestFollowUpId, latestFollowUp);
        editor.putInt("retry_starts_boot", bootCount())
                .putString("latest_question", lastSubmittedQuestion)
                .putString("latest_notebook_id", latestNotebookId)
                .putLong("latest_request_at", latestRequestAtWallMs)
                .putLong("question_started_at", questionStartedAtMs)
                .putLong("overall_elapsed_ms", overallElapsedMs);
        try {
            JSONObject durations = new JSONObject();
            for (Map.Entry<String, Long> entry : answerDurations.entrySet()) {
                if (entry.getKey() != null && entry.getValue() != null) {
                    durations.put(entry.getKey(), entry.getValue().longValue());
                }
            }
            editor.putString("answer_durations", durations.toString());
            JSONObject finished = new JSONObject();
            for (Map.Entry<String, Long> entry : answerFinishedAt.entrySet()) {
                if (entry.getKey() != null && entry.getValue() != null) {
                    finished.put(entry.getKey(), entry.getValue().longValue());
                }
            }
            editor.putString("answer_finished_at", finished.toString());
            JSONObject answerStartStamps = new JSONObject();
            for (Map.Entry<String, Long> entry : AnswerStarts.onlyFollowed(answerStarts,
                    latestRequestIds.values()).entrySet()) {
                answerStartStamps.put(entry.getKey(), entry.getValue().longValue());
            }
            editor.putString("answer_starts", answerStartStamps.toString());
            editor.putInt("answer_starts_boot", bootCount());
            JSONObject pauses = new JSONObject();
            for (Map.Entry<String, Long> entry : answerTiming.pauseTotals().entrySet()) {
                if (entry.getKey() != null && entry.getValue() != null) {
                    pauses.put(entry.getKey(), entry.getValue().longValue());
                }
            }
            editor.putString("answer_pause_ms", pauses.toString());
            JSONObject starts = new JSONObject();
            for (Map.Entry<String, Long> entry : answerTiming.pauseStarts().entrySet()) {
                if (entry.getKey() != null && entry.getValue() != null) {
                    starts.put(entry.getKey(), entry.getValue().longValue());
                }
            }
            editor.putString("answer_pause_started_at", starts.toString());
            StringBuilder interrupted = new StringBuilder();
            for (String id : answerTiming.interruptedAnswerIds()) {
                if (id == null || id.isEmpty()) continue;
                if (interrupted.length() > 0) interrupted.append('\n');
                interrupted.append(id);
            }
            editor.putString("answer_interrupted_ids", interrupted.toString());
        } catch (JSONException ignored) {
            // Timing persistence is best-effort; the on-screen ask still works.
        }
        editor.apply();
    }

    private void clearLatestRequest() {
        latestRequestIds.clear();
        retriedPreviousIds.clear();
        laneRetryRebind.clear();
        laneRetryStarts.clear();
        latestRequestedPanes.clear();
        displayedPanes.clear();
        displayPinned = false;
        previousAnswerIds.clear();
        lastSubmittedQuestion = "";
        latestFollowUp = null;
        latestFollowUpId = "";
        latestRequestAtWallMs = 0;
        askNotebookId = "";
        latestRequestAtElapsedMs = 0;
        questionStartedAtMs = 0;
        overallElapsedMs = -1;
        answerDurations.clear();
        answerFinishedAt.clear();
        answerTiming.clear();
        saveLatestRequest();
    }

    private void hidePairingUi() {
        if (pairing != null) pairing.setVisibility(View.GONE);
        if (pairingClosed != null) pairingClosed.setVisibility(View.GONE);
        pairingPending = false;
        applyPageAccessibility();
        applyDockVisibility(); // the prompt is gone: the dock returns
        pairingSeconds = -1;
        lastPairingSeconds = -1;
        lastPairingCode = "";
        rejectedPairingCode = "";
        pairingTimedOut = false;
        pairingActionMessage = "";
        pairingActionError = false;
        lastPairingProblem = 0;
        pairingFailure.clear();
    }

    private void renderPairing(JSONObject link) {
        JSONObject pending = link == null ? null : link.optJSONObject("pending");
        boolean closed = link != null && "closed".equals(link.optString("enrol"));
        boolean wasModalHidden = pairing.getVisibility() != View.VISIBLE;
        boolean wasClosedHidden = pairingClosed == null
                || pairingClosed.getVisibility() != View.VISIBLE;
        boolean becamePending = pending != null && !pairingPending;
        boolean newRequest = false;
        boolean showModal = PairingPrompt.showModal(pending != null);
        boolean showClosed = PairingPrompt.showClosedBanner(pending != null, closed);
        // pairingShowing() reads this flag, so set it first: the dock rule below (and the
        // editor's close after it) sees the request on the very first render.
        pairingPending = pending != null;
        pairing.setVisibility(showModal ? View.VISIBLE : View.GONE);
        // The dock is in front of the prompt in the same root: hide it before anything else
        // (closing the editor below restores it, and must find the prompt already showing).
        applyDockVisibility();
        if (pairingClosed != null) {
            pairingClosed.setVisibility(showClosed ? View.VISIBLE : View.GONE);
        }
        applyComposerState();
        // A pairing request needs the page: put the editor away, keeping the words in the card.
        if (showModal) putFocusAwayForPairing();
        if (pending != null) {
            String named = computerLabel(pending);
            // The pending computer may not be the one already paired: name it by its own label.
            String pendingNoun = ComputerWords.noun(named);
            String label = named.isEmpty()
                    ? getString(R.string.pairing_unnamed_computer, pendingNoun) : named;
            String formatted = PairingPrompt.formatCode(
                    pending.isNull("code") ? "" : pending.optString("code"));
            pairingSeconds = PairingPrompt.secondsFromField(
                    pending.has("seconds"), pending.isNull("seconds"), pending.opt("seconds"));
            newRequest = PairingPrompt.newRequest(!becamePending, lastPairingCode, formatted,
                    lastPairingSeconds, pairingSeconds);
            if (newRequest || pairingCode == null || pairingCode.getParent() == null) {
                installPairingSheet(label, formatted);
            }
            if (newRequest) {
                rejectedPairingCode = "";
                pairingTimedOut = false;
                pairingFailure.clear();
                pairingActionMessage = "";
                pairingActionError = false;
                lastPairingProblem = 0;
            }
            lastPairingCode = formatted;
            boolean validCode = PairingPrompt.validCode(formatted);
            setIfChanged(pairingCode, validCode ? formatted : "");
            pairingCode.setVisibility(validCode ? View.VISIBLE : View.GONE);
            pairingCode.setImportantForAccessibility(validCode
                    ? View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
                    : View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            pairingCode.setContentDescription(validCode
                    ? getString(R.string.pairing_code_label) + " " + PairingPrompt.spokenCode(formatted)
                    : "");
            int previousReportedSeconds = lastPairingSeconds;
            long previousReportedAtMs = lastPairingSecondsAtMs;
            lastPairingSeconds = pairingSeconds;
            lastPairingSecondsAtMs = SystemClock.elapsedRealtime();
            long sincePreviousReportMs = lastPairingSecondsAtMs - previousReportedAtMs;
            if (PairingPrompt.timedOut(pairingSeconds, previousReportedSeconds,
                    sincePreviousReportMs, newRequest)) {
                pairingTimedOut = true;
            }
            boolean rejected = !rejectedPairingCode.isEmpty()
                    && rejectedPairingCode.equals(formatted);
            pairingFailure.observe(formatted, previousReportedSeconds, sincePreviousReportMs, true,
                    link.optJSONObject("pc") != null,
                    pairingActionError ? pairingActionMessage
                            : rejected ? getString(R.string.pairing_code_mismatch) : "", "");
            int pairingProblem = pairingTimedOut ? R.string.pairing_expired
                    : rejected ? R.string.pairing_code_mismatch
                    : validCode ? 0 : R.string.pairing_code_missing;
            String message = pairingProblem != 0 ? getString(pairingProblem)
                    : pairingActionMessage;
            setIfChanged(pairingText, message);
            pairingText.setTextColor(parseHex(pairingTimedOut || rejected || pairingActionError
                    ? palette.error() : palette.ink()));
            if (!newRequest && pairingProblem != 0 && pairingProblem != lastPairingProblem) {
                pairing.announceForAccessibility(message);
            }
            lastPairingProblem = pairingProblem;
            TextView pairingHeader = findViewById(R.id.pairing_header);
            if (pairingCountdown != null) {
                String countdown = PairingPrompt.countdownText(pairingSeconds,
                        getString(R.string.pairing_countdown),
                        getString(R.string.pairing_expired_short));
                setIfChanged(pairingCountdown, countdown);
                pairingCountdown.setVisibility(countdown.isEmpty() ? View.GONE : View.VISIBLE);
                applyPairingCountdownTone();
            }
            if (pairingHeader != null) {
                String description = pairingHeader.getText().toString();
                if (validCode) description += " " + pairingCode.getContentDescription();
                if (!TextUtils.equals(pairingHeader.getContentDescription(), description)) {
                    pairingHeader.setContentDescription(description);
                }
            }
        } else if (closed) {
            pairingSeconds = -1;
            setIfChanged(findViewById(R.id.pairing_closed_header),
                    getString(R.string.pairing_closed_title));
            setIfChanged(findViewById(R.id.pairing_closed_text), pcWords(R.string.pairing_closed));
        } else {
            pairingSeconds = -1;
        }
        if (pending == null) {
            String actionProblem = !rejectedPairingCode.isEmpty()
                    ? getString(R.string.pairing_code_mismatch)
                    : pairingActionError ? pairingActionMessage : "";
            pairingFailure.observe(lastPairingCode, lastPairingSeconds,
                    SystemClock.elapsedRealtime() - lastPairingSecondsAtMs, false,
                    link != null && link.optJSONObject("pc") != null, actionProblem,
                    pairingTimedOut || PairingPrompt.lapsed(lastPairingSeconds,
                            SystemClock.elapsedRealtime() - lastPairingSecondsAtMs)
                            ? getString(R.string.pairing_expired) : "");
            pairingTimedOut = false;
            rejectedPairingCode = "";
            lastPairingCode = "";
            lastPairingSeconds = -1;
            pairingActionMessage = "";
            pairingActionError = false;
            lastPairingProblem = 0;
        }
        if (newRequest) {
            hideKeyboard();
            applyPairingTypography();
            TextView pairingHeader = findViewById(R.id.pairing_header);
            if (pairingHeader != null) {
                pairingHeader.post(() -> pairingHeader.performAccessibilityAction(
                        AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
            }
        }
        applyPageAccessibility();
        if (showClosed && wasClosedHidden && pairingClosed != null
                && pairingClosed.getVisibility() == View.VISIBLE) {
            resultsScroll.post(() -> resultsScroll.smoothScrollTo(0, 0));
        }
    }

    private void installPairingSheet(String computer, String code) {
        int height = getResources().getConfiguration().screenHeightDp;
        PairingSheetModel model = PairingSheetModel.create(computer, code, contentWidthDp, height,
                getResources().getConfiguration().fontScale,
                getString(R.string.pairing_sheet_title, computer),
                getString(R.string.pairing_sheet_instruction),
                getString(R.string.pairing_sheet_allow),
                getString(R.string.pairing_sheet_not_now));
        LinearLayout sheet = PairingSheetBuilder.build(this, model, typography, coverMode,
                themeColor(R.color.newspaper_paper), themeColor(R.color.newspaper_ink),
                () -> pairingAction("allow"), () -> pairingAction("deny"));
        LinearLayout body = findViewById(R.id.pairing_body);
        View oldActions = findViewById(R.id.pairing_actions);
        if (oldActions != null) oldActions.setVisibility(View.GONE);
        PairingSheetBuilder.replace(body, sheet, pairingText, pairingCountdown);
        pairingCode = sheet.findViewById(R.id.pairing_code);
        allow = sheet.findViewById(R.id.allow_pc);
        deny = sheet.findViewById(R.id.deny_pc);
        sheet.setFilterTouchesWhenObscured(true);
    }

    private void applyPairingTypography() {
        if (pairing == null) return;
        TextView header = findViewById(R.id.pairing_header);
        if (header != null) {
            typography.headline(header, typography.headingSp());
            header.setFocusable(true);
        }
        if (pairingText != null) typography.body(pairingText, typography.bodySp());
        TextView codeLabel = findViewById(R.id.pairing_code_label);
        if (codeLabel != null) typography.kicker(codeLabel);
        int codeSp = PairingPrompt.codeSizeSp(coverMode);
        if (pairingCode != null) {
            typography.display(pairingCode, codeSp);
            typography.tabular(pairingCode);
            typography.applyLineHeight(pairingCode, codeSp, 1.1f);
        }
        if (pairingCountdown != null) typography.state(pairingCountdown);
        TextView disclosure = findViewById(R.id.pairing_disclosure);
        if (disclosure != null) typography.body(disclosure, typography.bodySp());
        if (allow != null) typography.headline(allow, typography.headingSp());
        if (deny != null) typography.retry(deny);
        int pad = dp(PairingPrompt.paddingDp(coverMode));
        View body = findViewById(R.id.pairing_body);
        if (body != null) body.setPadding(pad, pad, pad, pad);
        View actions = findViewById(R.id.pairing_actions);
        if (actions != null) actions.setPadding(pad, dp(coverMode ? Space.XS : Space.S), pad, pad);
        layoutPairingForScreen(codeLabel, disclosure, actions);
        if (pairingClosed != null) {
            TextView closedHeader = findViewById(R.id.pairing_closed_header);
            TextView closedText = findViewById(R.id.pairing_closed_text);
            if (closedHeader != null) typography.headline(closedHeader, typography.headingSp());
            if (closedText != null) typography.body(closedText, typography.bodySp());
            if (reopen != null) typography.retry(reopen);
        }
    }

    /** Cover: tighter gaps and Allow / Not now in one row so nothing runs under the buttons. */
    private void layoutPairingForScreen(TextView codeLabel, TextView disclosure, View actions) {
        int gap = dp(PairingPrompt.gapDp(coverMode));
        setTopMargin(codeLabel, coverMode ? gap : dp(24));
        setTopMargin(disclosure, gap);
        PairingSheetBuilder.layoutActions(actions, allow, deny, coverMode);
    }

    private static void setTopMargin(View view, int px) {
        if (view == null || !(view.getLayoutParams() instanceof ViewGroup.MarginLayoutParams)) return;
        ViewGroup.MarginLayoutParams params = (ViewGroup.MarginLayoutParams) view.getLayoutParams();
        if (params.topMargin == px) return;
        params.topMargin = px;
        view.setLayoutParams(params);
    }

    private void applyPairingCountdownTone() {
        if (pairingCountdown == null) return;
        int color = themeColor(PairingPrompt.expired(pairingSeconds)
                ? R.color.newspaper_error
                : R.color.newspaper_ink);
        pairingCountdown.setTextColor(color);
    }

    private void renderAnswers(boolean preservePosition) {
        if (snapshot == null) return;
        JSONObject gpu = snapshot.optJSONObject("gpu");
        if (snapshot.optJSONObject("phone") == null || gpu == null) return;
        boolean computerConnected = computerLinkLive(snapshot);
        PageScrollAnchor.Position snapshotAnchor = preservePosition ? capturePageAnchor() : null;
        for (String pane : paneOrder) {
            JSONObject view = paneOf(snapshot, pane);
            PaneViews article = paneViews.get(pane);
            if (view != null && article != null) {
                if ("gpu".equals(pane)) nameGpuLane(article, view);
                if (PaneKeys.extra(pane)) nameExtraLane(article, pane, view);
                if ("phone".equals(pane)) namePhoneLane(article, view);
                renderPane(article, view, PaneKeys.pc(pane)
                        ? gpu.optJSONObject("link") : null, computerConnected);
            } else if (article != null && PaneKeys.extra(pane)) {
                setLiveSpeed(article, "");
                if (PaneKeys.pc(pane) && !computerConnected
                        && PcPausePolicy.openState(article.lastRenderedState)) {
                    setLaneState(article.state, article.card, pcWords(R.string.gpu_paused));
                    article.lastRenderedState = "paused";
                    updateExpanded(article);
                    updateWorking(article);
                }
            }
        }
        updateSummary();
        updateCompactLaneStatus();
        restorePageAnchor(snapshotAnchor, false);
    }

    private int yInScrollContent(View view) {
        return yInScrollContent(view, resultsScroll);
    }

    private int yInScrollContent(View view, ScrollView scroll) {
        int y = 0;
        View current = view;
        while (current != null && current != scroll) {
            y += current.getTop();
            if (!(current.getParent() instanceof View)) break;
            current = (View) current.getParent();
        }
        return y;
    }

    private void scheduleDeviceBandSettle() {
        resultsScroll.removeCallbacks(settleDeviceBand);
        resultsScroll.postDelayed(settleDeviceBand, BAND_SETTLE_DELAY_MS);
    }

    private void clearDeviceBand() {
        View content = resultsScroll.getChildAt(0);
        if (!pageReader.settles() || !allowPageAnchorRestore()
                || deviceBand == null || deviceBand.getParent() != content) return;
        int current = resultsScroll.getScrollY();
        int max = ScrollPolicy.maxScroll(content.getHeight(), resultsScroll.getHeight(),
                resultsScroll.getPaddingTop(), resultsScroll.getPaddingBottom());
        int bandBottom = yInScrollContent(deviceBand) + deviceBand.getHeight();
        int next = PageScrollAnchor.clearOfBand(current, bandBottom, max);
        if (next != current) resultsScroll.scrollTo(0, next);
    }

    private List<View> pageCards() {
        List<View> cards = new ArrayList<>();
        for (String pane : paneOrder) {
            PaneViews article = paneViews.get(pane);
            if (article != null && article.card.getParent() != null
                    && (!foldFrontPage() || article.card.getVisibility() == View.VISIBLE)) {
                cards.add(article.card);
            }
        }
        cards.sort((left, right) -> Integer.compare(yInScrollContent(left), yInScrollContent(right)));
        return cards;
    }

    private String pageCardKey(View card) {
        for (Map.Entry<String, PaneViews> entry : paneViews.entrySet()) {
            if (entry.getValue().card == card) return entry.getKey();
        }
        return null;
    }

    private View pageCard(String key) {
        PaneViews article = paneViews.get(key);
        return article == null ? null : article.card;
    }

    private PageScrollAnchor.Position capturePageAnchor() {
        if (resultsScroll == null) return null;
        List<View> cards = pageCards();
        if (cards.isEmpty()) return null;
        ScrollView scroll = foldReadingScroll == null ? resultsScroll : foldReadingScroll;
        int[] bottoms = new int[cards.size()];
        for (int i = 0; i < bottoms.length; i++) {
            bottoms[i] = yInScrollContent(cards.get(i), scroll) + cards.get(i).getHeight();
        }
        int scrollY = scroll.getScrollY();
        View card = cards.get(PageScrollAnchor.pickAnchorIndex(scrollY, bottoms));
        return new PageScrollAnchor.Position(pageCardKey(card), scrollY,
                yInScrollContent(card, scroll), card.getHeight());
    }

    private boolean allowPageAnchorRestore() {
        return CoverScreenPolicy.allowPageAnchorRestore(
                coverMode, !coverCancelledAnswerId.isEmpty(), false);
    }

    private void restoreAfterLayout(PageScrollAnchor.Position anchor) {
        if (anchor == null) return;
        resultsScroll.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            @Override public boolean onPreDraw() {
                resultsScroll.getViewTreeObserver().removeOnPreDrawListener(this);
                restorePageAnchor(anchor, true);
                return true;
            }
        });
    }

    private void restorePageAnchor(PageScrollAnchor.Position anchor, boolean reflow) {
        int restore = pageReader.nextRestore();
        if (anchor == null || resultsScroll == null) return;
        ScrollView scroll = foldReadingScroll == null ? resultsScroll : foldReadingScroll;
        PageScrollAnchor.Restore position = new PageScrollAnchor.Restore(
                anchor.scrollY(), false, reflow ? scroll.getScrollY() : anchor.scrollY());
        pageRestore = position;
        Runnable apply = () -> {
            if (pageReader.superseded(restore) || !allowPageAnchorRestore()) return;
            int current = scroll.getScrollY();
            View card = anchor.resolve(this::pageCard);
            if (card == null || card.getParent() == null) return;
            View content = scroll.getChildAt(0);
            int max = ScrollPolicy.maxScroll(content.getHeight(), scroll.getHeight(),
                    scroll.getPaddingTop(), scroll.getPaddingBottom());
            int bandBottom = deviceBand == null || deviceBand.getParent() != content ? 0
                    : yInScrollContent(deviceBand, scroll) + deviceBand.getHeight();
            int next = pageReader.target(anchor, yInScrollContent(card, scroll), card.getHeight(),
                    max, bandBottom, reflow);
            next = position.next(current, next, 0, false, false);
            if (next != PageScrollAnchor.Restore.SKIP && next != current) scroll.scrollTo(0, next);
            if (scroll == resultsScroll) setHeaderCollapse(scroll.getScrollY());
        };
        scroll.post(apply);
        if (!reduceMotionEnabled) {
            scroll.postDelayed(apply,
                    MotionPolicy.wallClockMs(LaneCardLayout.GROW_MS, animatorScale()));
        }
    }

    private void plainArticle(PaneViews article, String text) {
        article.renderedAnswerId = "";
        article.rawAnswer = "";
        article.words = 0;
        article.follow.reset();
        article.lastRenderedState = "";
        article.userScrolled = false;
        setPlainAnswer(article.answer, text);
        setLiveSpeed(article, "");
        if (article.bodyScroll != null) {
            article.programmaticScroll = true;
            article.bodyScroll.scrollTo(0, 0);
            article.programmaticScroll = false;
        }
        updateExpanded(article);
    }

    private void setWaitingLayout(PaneViews article, boolean waiting) {
        if (!PaneKeys.extra(article.pane)) return;
        setVisibilityIfNeeded(article.kicker, LaneCardLayout.waitingVisible(
                waiting, LaneCardLayout.Part.KICKER) ? View.VISIBLE : View.GONE);
        setVisibilityIfNeeded(article.heading, LaneCardLayout.waitingVisible(
                waiting, LaneCardLayout.Part.HEADING) ? View.VISIBLE : View.GONE);
        setVisibilityIfNeeded(article.answer, LaneCardLayout.waitingVisible(
                waiting, LaneCardLayout.Part.ANSWER) ? View.VISIBLE : View.GONE);
    }

    private void setLiveSpeed(PaneViews article, String speed) {
        setIfChanged(article.speed, speed);
        setVisibilityIfNeeded(article.speed, speed.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private static void setVisibilityIfNeeded(View view, int visibility) {
        if (view.getVisibility() != visibility) view.setVisibility(visibility);
    }

    private void clearNewspaperContent() {
        for (PaneViews article : paneViews.values()) {
            article.renderedAnswerId = "";
            article.rawAnswer = "";
            article.words = 0;
            article.follow.reset();
            setPlainAnswer(article.answer, "");
            setLiveSpeed(article, "");
            updateExpanded(article);
        }
        historyTiming = "";
        historyElapsed = "—";
        timingLanes = Collections.emptyList();
        updateFrontPageScoreboard(timingLanes);
    }

    /**
     * Whether renderPane shows this answer's text (rather than "Not asked this time" or a waiting
     * state). Keep in step with the guards at the top of renderPane.
     */
    private boolean answerShown(String paneName, JSONObject answer) {
        if (answer == null) return false;
        if (!latestRequestedPanes.isEmpty()) {
            String expectedId = latestRequestIds.get(paneName);
            if (!latestRequestedPanes.contains(paneName) || expectedId == null
                    || !expectedId.equals(answer.optString("id"))) return false;
        }
        String answerQuestion = answer.optString("question");
        if (!TextUtils.isEmpty(latestQuestion) && !TextUtils.isEmpty(answerQuestion)
                && !latestQuestion.equals(answerQuestion)) return false;
        return !(latestRequestedPanes.isEmpty() && latestAskedSeconds > 0
                && answer.optDouble("asked", 0) + 1 < latestAskedSeconds);
    }

    private void renderPane(PaneViews article, JSONObject pane, JSONObject link,
                            boolean computerConnected) {
        String paneName = article.pane;
        boolean isGpu = PaneKeys.pc(paneName);
        boolean extra = PaneKeys.extra(paneName);
        TextView stateView = article.state;
        JSONObject answer = pane.optJSONObject("answer");
        if (!latestRequestedPanes.isEmpty()) {
            if (!latestRequestedPanes.contains(paneName)) {
                setWaitingLayout(article, false);
                setLaneState(stateView, article.card, getString(R.string.not_asked_this_time));
                plainArticle(article, getString(R.string.not_asked_detail));
                return;
            }
            String expectedId = latestRequestIds.get(paneName);
            if (expectedId == null || answer == null) {
                int message = missingIdExpired(paneName)
                        ? missingAnswerMessage(Collections.singletonList(paneName)) : extra
                        ? R.string.waiting_turn : R.string.thinking;
                String answerState = answer == null ? "waiting" : answer.optString("state");
                boolean pcPaused = !awaitingReplugSnapshot && PcPausePolicy.paused(
                        paneName, answerState, computerConnected);
                if (pcPaused) {
                    message = R.string.gpu_paused;
                } else if (isGpu && open(answer) && awaitingReplugSnapshot) {
                    message = R.string.cable_checking;
                }
                setLaneState(stateView, article.card, pcWords(message));
                setWaitingLayout(article, extra && message == R.string.waiting_turn);
                if (!pcPaused) plainArticle(article, "");
                else setLiveSpeed(article, "");
                return;
            }
            if (!expectedId.equals(answer.optString("id"))) {
                setWaitingLayout(article, false);
                setLaneState(stateView, article.card, getString(R.string.not_asked_this_time));
                plainArticle(article, getString(R.string.not_asked_detail));
                return;
            }
        }
        if (answer == null) {
            setWaitingLayout(article, false);
            String state;
            if (isGpu) {
                JSONObject pc = link == null ? null : link.optJSONObject("pc");
                state = link == null ? pcWords(R.string.gpu_unavailable)
                        : pc == null ? pcWords(R.string.connect_pc)
                        : computerConnected && pane.optBoolean("ready") ? getString(R.string.ready_to_ask)
                        : pcWords(R.string.waiting_for_pc);
            } else {
                state = pane.optBoolean("ready") ? getString(R.string.ready_to_ask)
                        : getString(R.string.phone_model_unavailable);
            }
            setLaneState(stateView, article.card, state);
            plainArticle(article, getString(R.string.empty_answer));
            return;
        }
        String answerQuestion = answer.optString("question");
        if (!TextUtils.isEmpty(latestQuestion) && !TextUtils.isEmpty(answerQuestion)
                && !latestQuestion.equals(answerQuestion)) {
            setWaitingLayout(article, false);
            setLaneState(stateView, article.card, getString(R.string.not_asked_this_time));
            plainArticle(article, getString(R.string.not_asked_detail));
            return;
        }
        String state = answer.optString("state");
        String id = answer.optString("id");
        if (latestRequestedPanes.isEmpty() && latestAskedSeconds > 0
                && answer.optDouble("asked", 0) + 1 < latestAskedSeconds) {
            setWaitingLayout(article, false);
            setLaneState(stateView, article.card, getString(R.string.not_asked_this_time));
            plainArticle(article, getString(R.string.not_asked_detail));
            return;
        }
        if (("done".equals(state) || "failed".equals(state) || "cancelled".equals(state))
                && answerStarts.containsKey(id)
                && !answerDurations.containsKey(id)) {
            long finishedAt = observedAt(answer);
            answerDurations.put(id, Math.max(0, finishedAt - answerStarts.get(id)));
            answerFinishedAt.put(id, finishedAt);
            saveLatestRequest();
        }
        boolean sameRenderedAnswer = id.equals(article.renderedAnswerId);
        if (!sameRenderedAnswer) {
            article.renderedAnswerId = id;
            article.rawAnswer = "";
            article.words = 0;
            article.follow.reset();
            article.userScrolled = false;
            article.lastRenderedState = "";
            setPlainAnswer(article.answer, "");
            if (article.bodyScroll != null) {
                article.programmaticScroll = true;
                article.bodyScroll.scrollTo(0, 0);
                article.programmaticScroll = false;
            }
        }
        String answerText = AnswerDisplay.text(paneName, PcPausePolicy.textToDisplay(
                paneName, state, sameRenderedAnswer, article.rawAnswer, answer.optString("text")));
        String failureCode = answer.optString("error", answer.optString("code"));
        String stateWords = "answering".equals(state) && answerText.isEmpty()
                ? getString(R.string.thinking)
                : answerWords(paneName, state, id, answerText, failureCode);
        if ("done".equals(state) && (!"done".equals(article.lastRenderedState)
                || !answerText.equals(article.rawAnswer))) {
            String question = answer.optString("question");
            article.repeatsParentAnswer = latestFollowUp != null && latestFollowUp.matches(question)
                    && id.equals(latestRequestIds.get(paneName))
                    && FollowUpContext.repeatsParentAnswer(latestFollowUp,
                            historyStore.read(latestFollowUp.parentId()), paneName, answerText);
        }
        DeviceLayoutPolicy.SnapshotState projection = DeviceLayoutPolicy.snapshotState(
                cableConnected, pcConnection(snapshot.optJSONObject("gpu")) == Connection.CONNECTED,
                "paused".equals(state) || !awaitingReplugSnapshot
                        && PcPausePolicy.paused(paneName, state, computerConnected),
                "failed".equals(state), "answering".equals(state));
        boolean pcPaused = PaneKeys.pc(paneName)
                ? "Paused".equals(projection.lane)
                : PcPausePolicy.paused(paneName, state, cableConnected);
        String stateNote = "";
        if (pcPaused) {
            stateWords = pcWords(R.string.gpu_paused);
        } else if (isGpu && awaitingReplugSnapshot && open(answer)) {
            stateWords = pcWords(R.string.cable_checking);
        } else if (PaneKeys.pc(paneName) && "Working".equals(projection.lane)
                && !"loading".equals(state)) {
            stateWords = getString(R.string.streaming);
        } else if ("done".equals(state) && article.repeatsParentAnswer
                && !laneHealth.garbled(paneName, id) && !"garbled".equals(failureCode)
                && AnswerGuard.reason(answerText) == null) {
            stateNote = getString(R.string.follow_up_same_answer);
        }
        FollowUpContext.LaneStatus status = new FollowUpContext.LaneStatus(stateWords, stateNote);
        if (extra) {
            setLiveSpeed(article, LiveSpeedLabel.text(paneName, pane.opt("live_speed"), state,
                    answerShown(paneName, answer), status.display(), getString(R.string.streaming)));
        }
        setLaneState(stateView, article.card, status);
        if (extra && ("queued".equals(state) || "waiting".equals(state)
                || "loading".equals(state)) && !pcPaused
                && !AnswerDisplay.retainsLoadingPrefix(paneName, state, answerText)) {
            setWaitingLayout(article, true);
            plainArticle(article, "");
            return;
        }
        setWaitingLayout(article, false);
        if ("failed".equals(state) && ("low_memory".equals(answerText)
                || "model_start".equals(answerText))) answerText = "";
        if (!answerText.equals(article.rawAnswer)) {
            article.rawAnswer = answerText;
            article.words = NewspaperSummary.wordCount(answerText);
        }
        boolean reachedDone = "done".equals(state)
                && !"done".equals(article.lastRenderedState);
        boolean reachedPaused = pcPaused && !"paused".equals(article.lastRenderedState);
        article.lastRenderedState = pcPaused ? "paused" : state;
        boolean textChanged = setMarkdownText(article.answer, answerText, true,
                AnswerRenderState.provisional(state, answer.optString("finish")));
        alignArticleScroll(article, textChanged, reachedDone, reachedPaused);
        updateExpanded(article);
        updateWorking(article);
    }

    private String answerWords(String pane, String state, String id,
                               String answerText, String errorCode) {
        boolean isGpu = PaneKeys.pc(pane);
        if (laneHealth.garbled(pane, id) || "garbled".equals(errorCode)
                || AnswerGuard.reason(answerText) != null) {
            return pcWords(AnswerFailureLabel.resource(isGpu, answerText, "garbled"));
        }
        switch (state) {
            case "loading":
                return getString(R.string.answer_loading);
            case "queued":
            case "waiting":
                return getString(R.string.waiting_turn);
            case "answering":
                return getString(R.string.streaming);
            case "paused":
                // A phone lane pauses for a backend restart, not for the cable or the computer.
                return isGpu ? pcWords(R.string.gpu_paused) : getString(R.string.lane_paused);
            case "done":
                Long duration = answerDurations.get(id);
                boolean interrupted = isGpu && answerTiming.interrupted(id);
                long pauseMs = isGpu ? answerTiming.pauseMs(id, SystemClock.elapsedRealtime()) : 0;
                boolean pauseMeasured = isGpu && answerTiming.pauseMeasured(id);
                return AnswerTimingPolicy.doneLabel(duration, pauseMs, interrupted, pauseMeasured);
            case "cancelled":
                return getString(R.string.answer_stopped);
            case "failed":
                if ("low_memory".equals(errorCode) || "low_memory".equals(answerText)) {
                    return getString(R.string.model_low_memory);
                }
                if ("model_start".equals(errorCode) || "model_start".equals(answerText)) {
                    return getString(R.string.model_start_failed);
                }
                return pcWords(AnswerFailureLabel.resource(isGpu, answerText, errorCode));
            default:
                return getString(R.string.answer_waiting);
        }
    }

    private void updateSummary() {
        List<NewspaperSummary.Lane> lanes = new ArrayList<>();
        boolean allClosed = !latestRequestedPanes.isEmpty();
        for (String pane : orderedDevicePanes()) {
            PaneViews article = paneViews.get(pane);
            if (article == null) continue;
            JSONObject answer = answerOf(snapshot, pane);
            String id = answer == null ? "" : answer.optString("id");
            String shortLabel = article.modelLabel;
            boolean included = latestRequestedPanes.isEmpty()
                    ? answer != null && !latestQuestion.isEmpty()
                    && latestQuestion.equals(answer.optString("question"))
                    : latestRequestedPanes.contains(pane)
                    && (latestRequestIds.get(pane) == null
                    || id.equals(latestRequestIds.get(pane)));
            boolean currentId = latestRequestedPanes.isEmpty()
                    || id.equals(latestRequestIds.get(pane));
            boolean interrupted = included && currentId && PaneKeys.pc(pane)
                    && answerTiming.interrupted(id);
            long nowMs = SystemClock.elapsedRealtime();
            long pauseMs = PaneKeys.pc(pane) ? answerTiming.pauseMs(id, nowMs) : 0;
            boolean pauseMeasured = PaneKeys.pc(pane) && answerTiming.pauseMeasured(id);
            Long duration = included && currentId
                    ? AnswerTimingPolicy.displayDuration(answerDurations.get(id), pauseMs,
                            interrupted, pauseMeasured) : null;
            Long finishedAt = included && currentId
                    ? AnswerTimingPolicy.comparisonFinish(answerFinishedAt.get(id))
                    : null;
            boolean pending = included && ((latestRequestedPanes.contains(pane)
                    && latestRequestIds.get(pane) == null && !missingIdExpired(pane))
                    || currentId && open(answer));
            String stateText = article.state.getText().toString();
            String marker = included && currentId
                    ? AnswerTimingPolicy.rowMarker(stateText, interrupted, pauseMeasured) : null;
            if (marker == null && included && currentId && duration == null && !pending) {
                if (ErrorCopy.errorLine(stateText)) marker = "failed";
                else if (stateText.startsWith("Done")) marker = "unmeasured";
            }
            lanes.add(new NewspaperSummary.Lane(shortLabel, article.rawAnswer,
                    stateText, duration, finishedAt,
                    included, article.words, pending, marker, interrupted, pane));
        }
        for (String pane : latestRequestedPanes) {
            JSONObject answer = answerOf(snapshot, pane);
            String expectedId = latestRequestIds.get(pane);
            boolean pendingId = expectedId == null && !missingIdExpired(pane);
            boolean pendingAnswer = expectedId != null
                    && (answer == null || !expectedId.equals(answer.optString("id"))
                    || open(answer));
            if (pendingId || pendingAnswer) allClosed = false;
        }
        timingLanes = lanes;
        historyTiming = NewspaperSummary.timing(lanes);
        if (questionStartedAtMs <= 0) historyElapsed = "—";
        else {
            long elapsed = allClosed && overallElapsedMs >= 0 ? overallElapsedMs
                    : Math.max(0, SystemClock.elapsedRealtime() - questionStartedAtMs);
            if (allClosed) {
                // Freeze the total at the last lane's finish, not at "now": after an app
                // restart the first closed render can be minutes later. Lane finish times are
                // elapsedRealtime stamps, so measure from the question start, and correct any
                // stored total that disagrees (self-heals totals saved by older builds).
                Long total = NewspaperSummary.totalFromFinishes(lanes, questionStartedAtMs);
                if (total == null && overallElapsedMs < 0) total = elapsed;
                if (total != null && total != overallElapsedMs) {
                    overallElapsedMs = total;
                    saveLatestRequest();
                }
                elapsed = overallElapsedMs;
            }
            historyElapsed = NewspaperSummary.seconds(elapsed);
        }
        updateFrontPageScoreboard(lanes);
    }

    private void archiveQuestion(boolean replacing) {
        if (snapshot == null || latestRequestAtWallMs <= 0 || lastSubmittedQuestion.isEmpty()
                || latestRequestedPanes.isEmpty()) return;
        String issueId = Long.toString(latestRequestAtWallMs);
        if (issueId.equals(archivedIssueId) || issueId.equals(suppressedIssueId)) return;
        List<HistoryStore.Lane> lanes = new ArrayList<>();
        int completedLanes = 0;
        boolean anyInterrupted = false;
        for (String pane : orderedDevicePanes()) {
            if (!latestRequestedPanes.contains(pane)) continue;
            JSONObject answer = answerOf(snapshot, pane);
            String expectedId = latestRequestIds.get(pane);
            PaneViews article = paneViews.get(pane);
            if (article == null || expectedId == null || expectedId.isEmpty()) continue;
            if (answer != null && (!expectedId.equals(answer.optString("id"))
                    || !lastSubmittedQuestion.equals(answer.optString("question")))) continue;
            String state = textField(answer, "state");
            boolean finished = "done".equals(state) || "failed".equals(state)
                    || "cancelled".equals(state);
            if (!finished && (!replacing || !expectedId.equals(article.renderedAnswerId)
                    || article.rawAnswer.isEmpty())) continue;
            if (finished) completedLanes++;
            JSONObject model = paneOf(snapshot, pane);
            String label = article.heading.getText().toString();
            // Keep the model that wrote this answer, even if the slot now holds another one.
            String answerModel = textField(answer, "model");
            String slotLabel = textField(model, "label");
            String slotModel = textField(model, "model");
            String slotMaker = textField(model, "maker");
            String resolvedModel = answerModel.isEmpty()
                    ? ModelDisplay.firstNonBlank(PaneKeys.extra(pane) ? slotLabel : "", slotModel)
                    : answerModel;
            PhoneByline.ArchiveName phoneName = "phone".equals(pane)
                    ? PhoneByline.archived(answerModel, slotModel, getString(R.string.phone_heading))
                    : null;
            String maker = phoneName != null ? phoneName.maker
                    : ModelMaker.maker(AnsweredModel.maker(
                            PaneKeys.extra(pane) ? slotLabel : slotModel,
                            slotMaker, answerModel), resolvedModel);
            if (phoneName != null) {
                label = phoneName.title;
            } else if (PaneKeys.extra(pane)) {
                label = AnsweredModel.label(label, answerModel);
            } else if ("gpu".equals(pane)) {
                if (!resolvedModel.isEmpty()) label = ModelDisplay.label(resolvedModel);
            }
            String where = PaneKeys.shownWhere(pane,
                    model == null || model.isNull("where") ? "" : model.optString("where"));
            boolean interrupted = PaneKeys.pc(pane) && answerTiming.interrupted(expectedId);
            anyInterrupted |= interrupted;
            long pauseMs = PaneKeys.pc(pane)
                    ? answerTiming.pauseMs(expectedId, SystemClock.elapsedRealtime()) : 0;
            boolean pauseMeasured = PaneKeys.pc(pane) && answerTiming.pauseMeasured(expectedId);
            lanes.add(new HistoryStore.Lane(pane, label, maker, where,
                    article.archivedState, article.rawAnswer,
                    AnswerTimingPolicy.archivedDuration(answerDurations.get(expectedId),
                            pauseMs, interrupted, pauseMeasured)));
        }
        boolean complete = completedLanes == latestRequestedPanes.size();
        String sourceId = "";
        if (!pendingRefreshSourceId.isEmpty()
                && pendingRefreshQuestion.equals(lastSubmittedQuestion)) {
            sourceId = pendingRefreshSourceId;
        }
        try {
            if (!historyStore.archive(new HistoryStore.Issue(issueId, latestRequestAtWallMs,
                    typedQuestion(lastSubmittedQuestion), historyTiming, historyElapsed, lanes,
                    anyInterrupted, sourceId, latestNotebookId, latestParentId()), complete, replacing)) return;
            invalidateTopicScope(TopicGroupsCache.SCOPE_HISTORY);
            if (historyDialog != null && historyDialog.isShowing()) {
                refreshHistoryTopics(historyDialog);
            }
            if (historySearchInput != null
                    && !SearchQuery.parse(historySearchInput.getText().toString()).isEmpty()) {
                runHistorySearch(historySearchInput.getText().toString(), null);
            } else {
                fillHistoryRows();
            }
            fillFoldHistory();
            if (NotebookChatMembership.recordIfOwned(notebookChats, notebookStore,
                    askNotebookId, issueId, latestRequestAtWallMs) && notesPageRoot != null) {
                renderNotebookList();
            }
        } catch (IllegalArgumentException | ClassCastException failure) {
            error.setText(R.string.history_save_failed);
            return;
        }
        if (pendingRefreshQuestion.equals(lastSubmittedQuestion)) {
            pendingRefreshSourceId = "";
            pendingRefreshQuestion = "";
        }
        if (complete) archivedIssueId = issueId;
    }

    private void renderStatus() {
        if (!reachable || snapshot == null) {
            // No fresh snapshot: never claim CONNECTED, but keep the pause banner for work on screen.
            renderLinkBanner(false, hasVisiblePcWork());
            if (infoDialog != null && infoDialog.isShowing()) {
                setInfoPcStatus(infoDialog, Connection.UNKNOWN);
                updateInfoModelRows(infoDialog);
            }
            return;
        }
        JSONObject phone = snapshot.optJSONObject("phone");
        JSONObject gpu = snapshot.optJSONObject("gpu");
        JSONObject link = gpu == null ? null : gpu.optJSONObject("link");
        JSONObject pc = link == null ? null : link.optJSONObject("pc");
        JSONObject pending = link == null ? null : link.optJSONObject("pending");
        JSONObject phoneWork = phone == null ? null : phone.optJSONObject("answer");
        JSONObject gpuWork = gpu == null ? null : gpu.optJSONObject("answer");
        boolean computerConnected = computerLinkLive(snapshot);
        boolean extraOpen = false;
        boolean pcOpen = false;
        for (String pane : paneNames(snapshot)) {
            if (PaneKeys.pc(pane) && open(answerOf(snapshot, pane))) pcOpen = true;
        }
        // "Streaming…" and "Thinking…" describe the cards on screen. A lane the service still
        // lists but the page does not show must not hold the header after every card ended.
        List<String> shown = LaneSelection.participatingPanes(shownPanes(), computerConnected);
        // Count a card only if renderPane shows its answer (not "Not asked this time").
        Map<String, Boolean> displayed = new HashMap<>();
        for (String pane : shown) displayed.put(pane, answerShown(pane, answerOf(snapshot, pane)));
        boolean streaming = ShownLanes.streaming(shown, answerField(snapshot, shown, "state"),
                displayed);
        for (String pane : shown) {
            if (PaneKeys.extra(pane) && open(answerOf(snapshot, pane))) extraOpen = true;
        }
        if (!shown.contains("phone")) phoneWork = null;
        if (!shown.contains("gpu")) gpuWork = null;
        Connection connection = pcConnection(gpu);
        boolean pcPaused = pausedAfterFreshSnapshot
                || Boolean.FALSE.equals(cableConnected) && (pcOpen || hasVisiblePcWork());
        boolean pcError = computerConnected && pc != null && "error".equals(pc.optString("state"));
        DeviceLayoutPolicy.SnapshotState linkState = DeviceLayoutPolicy.snapshotState(
                cableConnected, connection == Connection.CONNECTED, pcPaused, pcError,
                hasVisibleStreamingPcAnswer());
        AnswerOutcome.Result outcome = AnswerOutcome.visible(
                currentAnswerOutcome(), connection == Connection.CONNECTED);
        // composerStop() is true while any shown lane is still open, so a shown lane that is
        // open without an ID keeps the notice.
        if (stopWaitingForId && !StopPolicy.noIdStillOpen(
                composerStop(), openAnswerIdsByPane(snapshot))) {
            stopWaitingForId = false;
        }
        String line;
        if (!computerConnected && !awaitingReplugSnapshot && pending == null && anyReadyPane(false)) {
            line = getString(StopPolicy.standaloneStatus(stopWaitingForId, streaming,
                    open(phoneWork) || extraOpen || awaitingAnswerId()));
        } else if (Boolean.FALSE.equals(cableConnected)) {
            line = pcOpen || hasVisiblePcWork() ? getString(R.string.paused_plug_cable)
                    : getString(R.string.info_usb_disconnected);
        } else if (awaitingReplugSnapshot) {
            line = pcWords(R.string.cable_checking);
        } else if (pending != null) {
            line = ComputerWords.apply(getString(R.string.pairing_pending),
                    ComputerWords.noun(computerLabel(pending)));
        } else if (linkState.status.equals("Paused")) {
            line = pcWords(R.string.gpu_paused);
        } else if (stopWaitingForId) {
            line = getString(R.string.stop_not_ready);
        } else if (awaitingAnswerId()) {
            line = getString(R.string.thinking);
        } else if (open(gpuWork) && connection == Connection.DISCONNECTED
                && !streaming) {
            line = pcWords(R.string.waiting_for_pc);
        } else if (streaming) {
            line = getString(R.string.streaming);
        } else if (open(phoneWork) || open(gpuWork) || extraOpen) {
            line = getString(R.string.thinking);
        } else if (connection == Connection.CONNECTED && cableConnected == null) {
            line = pcWords(R.string.cable_checking);
        } else if (outcome == AnswerOutcome.Result.FAILED) {
            line = getString(R.string.answers_failed);
        } else if (outcome == AnswerOutcome.Result.STOPPED
                || outcome == AnswerOutcome.Result.FINISHED) {
            line = connection == Connection.CONNECTED ? getString(R.string.ready_to_ask)
                    : pcWords(R.string.gpu_unavailable);
        } else if (connection == Connection.CONNECTED) {
            line = getString(R.string.ready_to_ask);
        } else if (connection == Connection.PREPARING) {
            line = pcWords(R.string.pc_getting_ready);
        } else if (pc != null) {
            line = pcWords(R.string.waiting_for_pc);
        } else if (link != null && "closed".equals(link.optString("enrol"))) {
            line = getString(R.string.pairing_closed_title);
        } else if (link != null) {
            line = pcWords(R.string.connect_pc);
        } else {
            line = pcWords(R.string.gpu_unavailable);
        }
        setMainStatus(line);
        renderLinkBanner(connection == Connection.CONNECTED, pcOpen || hasVisiblePcWork(), linkState);
        if (infoDialog != null && infoDialog.isShowing()) {
            updateInfoPcRows(infoDialog, gpu, connection);
            updateInfoModelRows(infoDialog);
        }
        applyErrorView();
    }

    private void setupDeviceBand() {
        deviceBand = findViewById(R.id.device_band);
        devicePhone = findViewById(R.id.device_phone);
        deviceComputer = findViewById(R.id.device_computer);
        devicePhoneKicker = findViewById(R.id.device_phone_kicker);
        devicePhoneName = findViewById(R.id.device_phone_name);
        deviceComputerKicker = findViewById(R.id.device_computer_kicker);
        deviceComputerName = findViewById(R.id.device_computer_name);
        updateDeviceKickers();
        deviceLink = findViewById(R.id.device_link);
        String configuredName = null;
        try {
            configuredName = Settings.Global.getString(getContentResolver(), "device_name");
        } catch (RuntimeException ignored) {
            // The model still identifies the phone when its saved device name is unavailable.
        }
        setIfChanged(devicePhoneName, DeviceLayoutPolicy.phoneName(configuredName, Build.MODEL,
                getString(R.string.device_phone_name)));
        refreshColumnHeadings();
        deviceBand.setContentDescription(getString(DeviceLayoutPolicy.description(deviceLinkState),
                devicePhoneName.getText().toString(),
                ComputerWords.title(ComputerWords.current())));
    }

    private void applyDeviceBandMode() {
        if (frontPageEnabled || deviceBand == null) return;
        boolean largeFontInner = NewspaperLayoutDecision.stackedHeader(
                getResources().getConfiguration().fontScale, compactLayout, landscapeLayout);
        if (largeFontInner) {
            deviceBand.setOrientation(LinearLayout.VERTICAL);
            devicePhone.setLayoutParams(new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            LinearLayout.LayoutParams linkParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            linkParams.topMargin = dp(Space.XS);
            linkParams.bottomMargin = dp(Space.XS);
            deviceLink.setLayoutParams(linkParams);
            deviceComputer.setLayoutParams(new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        }
        devicePhoneKicker.setVisibility(coverMode ? View.GONE : View.VISIBLE);
        deviceComputerKicker.setVisibility(coverMode ? View.GONE : View.VISIBLE);
        for (LinearLayout panel : new LinearLayout[]{devicePhone, deviceComputer}) {
            panel.setMinimumHeight(dp(coverMode ? 44 : 64));
            int pad = dp(Space.S);
            panel.setPadding(pad, pad, pad, pad);
        }
    }

    private void renderDeviceBand(boolean linkConnected) {
        renderDeviceBand(linkConnected, null);
    }

    private void renderDeviceBand(boolean linkConnected,
            DeviceLayoutPolicy.SnapshotState suppliedProjection) {
        if (deviceBand == null) return;
        JSONObject gpu = snapshot == null ? null : snapshot.optJSONObject("gpu");
        JSONObject link = gpu == null ? null : gpu.optJSONObject("link");
        JSONObject pc = link == null ? null : link.optJSONObject("pc");
        JSONObject pending = link == null ? null : link.optJSONObject("pending");
        String name = computerLabel(pc);
        if (name.isEmpty()) name = computerLabel(pending);
        if (name.isEmpty()) name = ComputerWords.title(ComputerWords.current());
        boolean errorState = offline || computerLinkLive(snapshot)
                && pc != null && "error".equals(pc.optString("state"));
        DeviceLayoutPolicy.SnapshotState projection = awaitingReplugSnapshot && !offline
                ? DeviceLayoutPolicy.snapshotState(cableConnected, false, false, false, false)
                : suppliedProjection == null
                ? DeviceLayoutPolicy.snapshotState(
                cableConnected, linkConnected, pausedAfterFreshSnapshot
                        || Boolean.FALSE.equals(cableConnected) && hasVisiblePcWork(), errorState,
                hasVisibleStreamingPcAnswer()) : suppliedProjection;
        deviceLinkState = projection.band;
        setIfChanged(deviceComputerName, name);
        refreshColumnHeadings();
        setIfChanged(deviceLink, getString(DeviceLayoutPolicy.linkLabel(deviceLinkState)));
        if (!frontPageEnabled) {
            String description = getString(DeviceLayoutPolicy.description(deviceLinkState),
                    devicePhoneName.getText().toString(), name);
            if (!TextUtils.equals(deviceBand.getContentDescription(), description)) {
                deviceBand.setContentDescription(description);
            }
        }
        styleDeviceBand();
        if (connectionHelp != null) {
            connectionHelp.setVisibility(deviceLinkState == DeviceLayoutPolicy.LinkState.CONNECTED
                    || pending != null ? View.GONE : View.VISIBLE);
            styleChromeOutline(connectionHelp);
        }
        if (frontPageEnabled && deviceBand.getParent() instanceof ViewGroup) {
            ViewGroup parent = (ViewGroup) deviceBand.getParent();
            refreshFrontPageDeviceBand(name, parent, parent.indexOfChild(deviceBand));
        }
    }

    private void styleDeviceBand() {
        if (deviceBand == null) return;
        devicePhone.setBackground(panelDrawable(palette.stroke()));
        deviceComputer.setBackground(panelDrawable(palette.stroke()));
        devicePhoneKicker.setTextColor(parseHex(palette.label()));
        deviceComputerKicker.setTextColor(parseHex(palette.label()));
        devicePhoneName.setTextColor(parseHex(palette.ink()));
        deviceComputerName.setTextColor(parseHex(palette.ink()));
        deviceLink.setTextColor(parseHex(DeviceLayoutPolicy.linkColor(deviceLinkState, palette)));
    }

    private boolean hasVisibleStreamingPcAnswer() {
        if (!computerLinkLive(snapshot)) return false;
        List<String> shown = shownPanes();
        Map<String, Boolean> displayed = new HashMap<>();
        for (String pane : shown) {
            if (PaneKeys.pc(pane)) {
                displayed.put(pane, answerShown(pane, answerOf(snapshot, pane)));
            }
        }
        return ShownLanes.streaming(shown, answerField(snapshot, shown, "state"), displayed);
    }

    private AnswerOutcome.Result currentAnswerOutcome() {
        if (snapshot == null || latestRequestedPanes.isEmpty()) return AnswerOutcome.Result.NONE;
        List<String> shown = shownPanes();
        return ShownLanes.outcome(latestRequestedPanes, shown,
                answerField(snapshot, shown, "id"), latestRequestIds,
                answerField(snapshot, shown, "state"));
    }

    private void showWelcome() {
        // Mark on dismissal so a layout rebuild during welcome can show it again.
        Dialog dialog = new Dialog(this, R.style.LinkDialogTheme);
        openAlerts.add(dialog);
        dialog.setOnDismissListener(ignored -> {
            openAlerts.remove(dialog);
            if (!isChangingConfigurations() && !recreating) {
                getPreferences(MODE_PRIVATE).edit().putBoolean("welcome_seen", true).apply();
            }
        });
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(16), dp(16), dp(16), dp(12));
        TextView title = headingText(getString(R.string.welcome_title));
        title.setAccessibilityHeading(true);
        content.addView(title);
        content.addView(bodyText(getString(R.string.welcome_steps)));
        Button install = outlineButton(getString(R.string.welcome_install_companion));
        install.setOnClickListener(view -> openCompanionSetup());
        content.addView(install);
        Button setup = outlineButton(getString(coverMode
                ? R.string.welcome_open_phone : R.string.welcome_get_started));
        setup.setOnClickListener(view -> {
            dialog.dismiss();
            showConnectionHelp();
        });
        content.addView(setup);
        Button phone = outlineButton(getString(R.string.welcome_ask_phone));
        phone.setOnClickListener(view -> dialog.dismiss());
        content.addView(phone);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(content);
        dialog.setContentView(scroll);
        dialog.show();
        applyPaletteToAlert(dialog);
    }

    private void openCompanionSetup() {
        String url = getString(R.string.welcome_companion_setup_url);
        Intent share = new Intent(Intent.ACTION_SEND);
        share.setType("text/plain");
        share.putExtra(Intent.EXTRA_TEXT, url);
        Intent open = new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url));
        Intent chooser = Intent.createChooser(share, getString(R.string.welcome_install_companion));
        chooser.putExtra(Intent.EXTRA_INITIAL_INTENTS, new Intent[]{open});
        startActivity(chooser);
    }

    private void showConnectionHelp() {
        Dialog dialog = new Dialog(this, R.style.LinkDialogTheme);
        openAlerts.add(dialog);
        dialog.setOnDismissListener(ignored -> openAlerts.remove(dialog));
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(16), dp(16), dp(16), dp(12));
        TextView title = headingText(getString(R.string.connection_help_title));
        title.setAccessibilityHeading(true);
        content.addView(title);
        if (deviceLinkState != DeviceLayoutPolicy.LinkState.WAITING) {
            content.addView(bodyText(getString(DeviceLayoutPolicy.linkLabel(deviceLinkState))));
        }
        content.addView(bodyText(getString(R.string.connection_help_steps)));
        if (coverMode) content.addView(bodyText(getString(R.string.welcome_open_phone)));
        Button close = outlineButton(getString(R.string.close));
        close.setOnClickListener(view -> dialog.dismiss());
        content.addView(close);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(content);
        dialog.setContentView(scroll);
        Window window = dialog.getWindow();
        if (window != null) window.setGravity(Gravity.BOTTOM);
        dialog.show();
        if (window != null) window.setLayout(WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.WRAP_CONTENT);
        applyPaletteToAlert(dialog);
    }

    /** Cable-out banner sits under the masthead. The device band owns the link state. */
    private void setupLinkBanner() {
        ViewGroup root = (ViewGroup) header.getParent();
        if (root == null) return;
        int afterHeader = root.indexOfChild(header) + 1;
        cableBanner = new LinearLayout(this);
        cableBanner.setOrientation(LinearLayout.VERTICAL);
        cableBanner.setPadding(dp(12), dp(8), dp(12), dp(8));
        cableBanner.setVisibility(View.GONE);
        cableBanner.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        cableBannerTitle = headingText("");
        cableBannerBody = bodyText(LinkBanner.BODY);
        // TalkBack reads the banner once, from its description, not each line again.
        cableBannerTitle.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        cableBannerBody.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        cableBanner.addView(cableBannerTitle);
        cableBanner.addView(cableBannerBody);
        root.addView(cableBanner, afterHeader, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
    }

    private void renderLinkBanner(boolean linkConnected, boolean computerWorkVisible) {
        renderDeviceBand(linkConnected);
        renderCableBanner(computerWorkVisible);
    }

    private void renderLinkBanner(boolean linkConnected, boolean computerWorkVisible,
            DeviceLayoutPolicy.SnapshotState projection) {
        renderDeviceBand(linkConnected, projection);
        renderCableBanner(computerWorkVisible);
    }

    private void renderCableBanner(boolean computerWorkVisible) {
        if (cableBanner == null) return;
        String noun = ComputerWords.current();
        boolean banner = !coverMode && LinkBanner.showBanner(cableConnected, computerWorkVisible);
        if (banner) {
            cableBanner.setVisibility(View.VISIBLE);
            // Inverted ink, like the paused chip: a planned pull is a pause, not an error.
            int ink = parseHex(palette.ink());
            int paper = parseHex(palette.paper());
            cableBanner.setBackgroundColor(ink);
            setIfChanged(cableBannerTitle, typography.readerEnabled()
                    ? getString(R.string.reader_cable_out_heading, ComputerWords.title(noun))
                    : LinkBanner.title(noun));
            cableBannerTitle.setTextColor(paper);
            cableBannerBody.setTextColor(paper);
            String description = LinkBanner.description(noun);
            if (!TextUtils.equals(cableBanner.getContentDescription(), description)) {
                cableBanner.setContentDescription(description);
            }
        } else {
            cableBanner.setVisibility(View.GONE);
            // Cleared so the next pull is announced again.
            cableBanner.setContentDescription(null);
        }
    }

    /** Phone heat: listens only while the app is in front; Android calls back on change. */
    private void startHeatMeter() {
        if (heatMeter == null) return;
        PowerManager power = getSystemService(PowerManager.class);
        if (power == null) {
            showHeat(-1);
            return;
        }
        int current = -1;
        try {
            current = power.getCurrentThermalStatus();
        } catch (RuntimeException ignored) {
            // No reading: the meter stays hidden.
        }
        showHeat(current);
        if (heatRegistered) return;
        try {
            if (heatListener == null) {
                // A callback queued just before onPause() must not touch the view afterwards.
                heatListener = status -> {
                    if (heatRegistered) showHeat(status);
                };
            }
            power.addThermalStatusListener(getMainExecutor(), heatListener);
            heatRegistered = true;
        } catch (RuntimeException ignored) {
            // No change callbacks on this device: the reading above refreshes on resume.
        }
    }

    private void stopHeatMeter() {
        if (!heatRegistered) return;
        heatRegistered = false;
        PowerManager power = getSystemService(PowerManager.class);
        if (power == null || heatListener == null) return;
        try {
            power.removeThermalStatusListener(heatListener);
        } catch (RuntimeException ignored) {
            // Already gone.
        }
    }

    /** Ink while cool or warm, an inverted ink chip while hot; hidden for an unknown status. */
    private void showHeat(int status) {
        heatStatus = status;
        refreshFrontPageMasthead();
        if (heatMeter == null) return;
        if (!HeatMeter.known(status)) {
            heatMeter.setVisibility(View.GONE);
            refreshFrontPageMasthead();
            if (coverMode) applyCoverSpacePolicy();
            return;
        }
        boolean compactHeat = coverMode || compactLayout;
        typography.body(heatMeter, typography.bodySp());
        String word = getString(HeatMeter.word(status));
        setIfChanged(heatMeter, getString(HeatMeter.label(compactHeat), word));
        String chip = HeatMeter.chipColor(status, palette);
        heatMeter.setTextColor(parseHex(HeatMeter.textColor(status, palette)));
        heatMeter.setBackgroundColor(chip == null ? Color.TRANSPARENT : parseHex(chip));
        heatMeter.setContentDescription(getString(R.string.heat_description, word));
        // The Front Page shows heat in its one-line masthead; the old row stays hidden there.
        heatMeter.setVisibility(frontPageEnabled ? View.GONE : View.VISIBLE);
        refreshFrontPageMasthead();
        if (coverMode) applyCoverSpacePolicy();
    }

    private void showBattery(Intent battery) {
        if (batteryNotice == null) return;
        typography.body(batteryNotice, typography.bodySp());
        boolean low = battery != null && BatteryNotice.show(
                battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1),
                battery.getIntExtra(BatteryManager.EXTRA_SCALE, 0),
                battery.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0);
        batteryNotice.setVisibility(low ? View.VISIBLE : View.GONE);
        setIfChanged(batteryNotice, low ? getString(R.string.battery_low) : "");
    }

    private boolean hasVisiblePcWork() {
        for (String pane : paneOrder) {
            if (!PaneKeys.pc(pane)) continue;
            PaneViews article = paneViews.get(pane);
            if (open(answerOf(snapshot, pane)) || article != null
                    && latestRequestedPanes.contains(pane)
                    && isPausedDateline(article)) return true;
        }
        return false;
    }

    private boolean isPausedDateline(PaneViews article) {
        return pcWords(R.string.gpu_paused).contentEquals(article.state.getText());
    }

    private Connection pcConnection(JSONObject gpu) {
        if (awaitingReplugSnapshot || !reachable || gpu == null) return Connection.UNKNOWN;
        if (Boolean.FALSE.equals(cableConnected)) return Connection.USB_DISCONNECTED;
        JSONObject link = gpu.optJSONObject("link");
        if (link != null && link.optJSONObject("pending") != null) return Connection.PAIRING;
        JSONObject pc = link == null ? null : link.optJSONObject("pc");
        long now = SystemClock.elapsedRealtime();
        boolean live = pc != null && pc.optBoolean("live");
        boolean readyGrace = PcHeartbeat.readyGrace(pc != null, lastGoodPcAtMs,
                now, LINK_STATUS_HOLD_MS);
        if (live && gpu.optBoolean("ready") || readyGrace) return Connection.CONNECTED;
        if (PcHeartbeat.liveOrInGrace(pc != null, live, lastPcLiveAtMs,
                now, LINK_STATUS_HOLD_MS)) {
            return Connection.PREPARING;
        }
        return Connection.DISCONNECTED;
    }

    private String infoPcStatus(Connection connection) {
        switch (connection) {
            case USB_DISCONNECTED: return getString(R.string.info_usb_disconnected);
            case UNAVAILABLE: return getString(R.string.info_unavailable);
            case PAIRING: return getString(R.string.info_pairing_requested);
            case CONNECTED: return getString(R.string.info_pc_connected);
            case PREPARING: return getString(R.string.info_pc_preparing);
            case DISCONNECTED: return getString(R.string.info_pc_disconnected);
            default: return getString(R.string.info_unknown);
        }
    }

    private void setInfoPcStatus(Dialog dialog, Connection connection) {
        infoPcConnection = connection == null ? Connection.UNKNOWN : connection;
        Connection status = SettingsPcState.infoConnection(infoPcConnection, cableConnected, offline);
        TextView view = dialog.findViewById(R.id.info_pc_status);
        if (view == null) throw new IllegalStateException("Info PC status view was not built");
        InfoPageBuilder.setRowValue(view, getString(R.string.info_field_status),
                infoPcStatus(status));
        view.setTextColor(parseHex(palette.colorForTone(SettingsPcState.tone(status))));
    }

    private String infoPairingStatus(SettingsPcState.Pairing pairing) {
        switch (pairing) {
            case REQUESTED: return getString(R.string.info_pairing_requested);
            case CLOSED: return getString(R.string.info_pairing_closed);
            case SAVED: return pcWords(R.string.info_pairing_saved);
            case NONE: return pcWords(R.string.info_pairing_none);
            default: return getString(R.string.info_unknown);
        }
    }

    private void updateInfoPcRows(Dialog dialog, JSONObject gpu, Connection connection) {
        JSONObject link = gpu == null ? null : gpu.optJSONObject("link");
        JSONObject pc = link == null ? null : link.optJSONObject("pc");
        SettingsPcState rows = SettingsPcState.from(link != null, pc != null,
                link != null && link.optJSONObject("pending") != null,
                link != null && "closed".equals(link.optString("enrol")),
                pcLabel(gpu), pcFingerprint(pc), connection, reachable);
        String pcText = pc == null ? pcWords(R.string.info_no_pc)
                : rows.label.isEmpty() ? pcWords(R.string.pc) : rows.label;
        String idText = pc == null ? pcWords(R.string.info_no_pc)
                : rows.fingerprint.isEmpty() ? getString(R.string.info_pc_id_unavailable)
                : rows.fingerprint;
        // One main-thread pass keeps the Settings rows on the same snapshot.
        // Clear a departed PC's status before showing "No PC selected".
        boolean hasStatus = dialog.findViewById(R.id.info_pc_status) != null;
        if (pc == null && hasStatus) setInfoPcStatus(dialog, rows.connection);
        InfoPageBuilder.setRowValue(dialog.findViewById(R.id.info_pc),
                getString(R.string.info_field_name), pcText);
        InfoPageBuilder.setRowValue(dialog.findViewById(R.id.info_pc_id),
                getString(R.string.info_field_id), idText);
        if (pc != null && hasStatus) setInfoPcStatus(dialog, rows.connection);
        TextView pairingView = dialog.findViewById(R.id.info_pairing);
        InfoPageBuilder.setRowValue(pairingView, getString(R.string.info_field_pairing),
                infoPairingStatus(rows.pairing));
        applyTone(pairingView);
        View forgetPc = dialog.findViewById(R.id.info_forget_pc);
        if (forgetPc != null) InfoPageBuilder.updateForgetAction(forgetPc, rows, isBusy());
    }

    private void fillTimingRows(LinearLayout container, String timing) {
        for (TimingRows.Row row : TimingRows.parse(timing)) {
            if (row.note()) {
                TextView note = addTimingNote(container);
                note.setText(row.label);
                applyTone(note);
                keepColor(note);
                continue;
            }
            LinearLayout line = addTimingLine(container);
            TextView label = (TextView) line.getChildAt(0);
            TextView value = (TextView) line.getChildAt(1);
            label.setText(row.label);
            value.setText(row.value);
            int color = parseHex(palette.colorForTone(TimingRows.tone(row, null)));
            label.setTextColor(color);
            value.setTextColor(color);
            keepColor(label);
            keepColor(value);
        }
    }

    private TextView addTimingNote(LinearLayout container) {
        TextView note = stateText("");
        typography.tabular(note);
        note.setPadding(0, dp(Space.XS), 0, dp(Space.XS));
        container.addView(note, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        return note;
    }

    private LinearLayout addTimingLine(LinearLayout container) {
        LinearLayout line = new LinearLayout(this);
        line.setOrientation(LinearLayout.HORIZONTAL);
        line.setGravity(Gravity.BOTTOM);
        line.setPadding(0, dp(Space.XS), 0, dp(Space.XS));
        TextView label = bodyText("");
        label.setSingleLine(false);
        TextView value = bodyText("");
        typography.tabular(value);
        value.setTag(R.id.reader_metric, Boolean.TRUE);
        value.setGravity(Gravity.END);
        value.setMinWidth(dp(56));
        line.addView(label, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams valueParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        valueParams.leftMargin = dp(12);
        line.addView(value, valueParams);
        container.addView(line, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        return line;
    }

    /** A string resource with "PC" replaced by the paired computer's noun (MacBook, Mac or PC). */
    private String pcWords(int id) {
        return ComputerWords.apply(getString(id));
    }

    private String pcWords(int id, Object... args) {
        String template = ComputerWords.apply(getString(id));
        return args.length == 0 ? template : String.format(template, args);
    }

    /** Remember a fixed label that names the computer, so a new pairing can rename it. */
    private void pcLabelled(TextView view, String original) {
        if (view == null || original == null || original.indexOf("PC") < 0) return;
        pcLabelledViews.put(view, original);
        view.setText(ComputerWords.apply(original));
    }

    /** Static XML labels that name the computer; dynamic views are re-set on every render. */
    private void pcLabelStatic(View root, int[][] idsAndStrings) {
        if (root == null) return;
        for (int[] pair : idsAndStrings) {
            View view = root.findViewById(pair[0]);
            if (view instanceof TextView) pcLabelled((TextView) view, getString(pair[1]));
        }
    }

    /**
     * Follow the paired computer. A snapshot that confirms no PC is paired (and none pending)
     * resets the noun to the neutral "computer"; a transient connection loss keeps it.
     */
    private void observeComputer(String label, JSONObject link, JSONObject pc) {
        boolean changed = link != null && pc == null && link.optJSONObject("pending") == null
                ? ComputerWords.set(ComputerWords.COMPUTER) : ComputerWords.observe(label);
        if (!changed) return;
        getPreferences(MODE_PRIVATE).edit().putString("computer_noun", ComputerWords.current()).apply();
        for (Map.Entry<TextView, String> entry : pcLabelledViews.entrySet()) {
            entry.getKey().setText(ComputerWords.apply(entry.getValue()));
        }
    }

    /** The model recorded on a lane's current answer; "" when there is no answer or model. */
    private static String answeredModel(JSONObject lane) {
        JSONObject answer = lane == null ? null : lane.optJSONObject("answer");
        return answer == null || answer.isNull("model") ? "" : answer.optString("model", "").trim();
    }

    /** A computer's display label; JSON null or a missing object is "" (optString would say "null"). */
    private static String computerLabel(JSONObject computer) {
        return computer == null || computer.isNull("label") ? "" : computer.optString("label", "").trim();
    }

    private static void setIfChanged(TextView view, String text) {
        if (view != null && !text.contentEquals(view.getText())) view.setText(text);
    }

    private void setLaneState(TextView stateView, View card, String text) {
        setLaneState(stateView, card, new FollowUpContext.LaneStatus(text, ""));
    }

    private void setLaneState(TextView stateView, View card, FollowUpContext.LaneStatus status) {
        String text = status.display();
        PaneViews matchingArticle = null;
        for (PaneViews article : paneViews.values()) {
            if (article.state == stateView) {
                matchingArticle = article;
                break;
            }
        }
        // Hide the raw live label before changing it; TalkBack should hear only "Working".
        if (matchingArticle != null) {
            matchingArticle.archivedState = status.archived();
            stateView.setVisibility(View.GONE);
        }
        String kindBefore = MotionPolicy.stateKind(UiPalette.tone(stateView.getText()),
                WorkingIndicator.working(stateView.getText()));
        // For a stopped lane, set the new words while hidden; updateWorking reveals them.
        setIfChanged(stateView, text);
        applyTone(stateView);
        if (card != null) applyLaneFrameStroke(card, text, UiPalette.tone(text) == UiPalette.Tone.PAUSED);
        if (matchingArticle != null) {
            boolean paused = UiPalette.tone(text) == UiPalette.Tone.PAUSED;
            if (paused) setIfChanged(matchingArticle.recoveryPrompt, pausePrompt(matchingArticle.pane));
            setVisibilityIfNeeded(matchingArticle.recoveryPrompt, paused ? View.VISIBLE : View.GONE);
            updateWorking(matchingArticle);
        }
        // Waiting -> answering -> Done / Stopped / Paused: the new line fades in once. Words
        // and seconds inside one kind change silently, so streaming never flickers.
        String kindAfter = MotionPolicy.stateKind(UiPalette.tone(text), WorkingIndicator.working(text));
        if (initialRevealDone && MotionPolicy.fadeOnStateChange(kindBefore, kindAfter, reduceMotionEnabled)) {
            View shown = matchingArticle == null ? stateView : matchingArticle.card;
            fadeIn(shown, MotionPolicy.Kind.STATE);
        }
        syncWorkingAnimation();
    }

    /** Opacity only: no colour, size or position change, so nothing flashes or reflows. */
    private void fadeIn(View view, MotionPolicy.Kind kind) {
        if (view == null) return;
        view.animate().cancel();
        if (reduceMotionEnabled || !view.isShown()) {
            view.setAlpha(1f);
            return;
        }
        view.setAlpha(0f);
        view.animate().alpha(1f).setDuration(MotionPolicy.durationMs(kind, false))
                .setInterpolator(new DecelerateInterpolator()).start();
    }

    private TextView workingLine(TextView stateView, PaneViews article) {
        TextView view = new TextView(this);
        typography.state(view); // the state slot (S5 face, tabular numbers), same size as above
        view.setSingleLine(true);
        view.setEllipsize(TextUtils.TruncateAt.END);
        view.setIncludeFontPadding(stateView.getIncludeFontPadding());
        view.setPadding(stateView.getPaddingLeft(), stateView.getPaddingTop(),
                stateView.getPaddingRight(), stateView.getPaddingBottom());
        view.setTextColor(themeColor(R.color.newspaper_ink));
        // Read the latest count on focus without changing the live text on every word.
        view.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host,
                    AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setContentDescription(strokeContentDescription(article.state.getText()));
            }
        });
        view.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        return view;
    }

    private TextView workingCountLine() {
        TextView view = new TextView(this);
        typography.state(view);
        view.setTag(R.id.reader_metric, Boolean.TRUE);
        view.setTextColor(themeColor(R.color.newspaper_ink));
        view.setSingleLine(true);
        view.setEllipsize(TextUtils.TruncateAt.END);
        view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return view;
    }

    /** Color-only span: changing its alpha needs a draw, never a new text layout. */
    private static final class AlphaColorSpan extends CharacterStyle implements UpdateAppearance {
        private final int rgb;
        private int alpha = 255;

        AlphaColorSpan(int color) {
            rgb = color & 0x00FFFFFF;
        }

        boolean setAlpha(float amount) {
            int next = Math.round(255f * amount);
            if (alpha == next) return false;
            alpha = next;
            return true;
        }

        @Override public void updateDrawState(TextPaint paint) {
            paint.setColor(rgb | (alpha << 24));
        }
    }

    private static final class WorkingSpans {
        String line = "";
        int ink;
        AlphaColorSpan bullet;
        final AlphaColorSpan[] dots = new AlphaColorSpan[WorkingIndicator.DOT_COUNT];
    }

    private void setWorkingText(TextView view, WorkingSpans spans, String line) {
        // One helper normalises the line and computes every span range from that same text.
        WorkingIndicator.Styling plan = WorkingIndicator.styling(line);
        int ink = themeColor(R.color.newspaper_ink);
        if (plan.text.equals(spans.line) && ink == spans.ink) return;
        SpannableString styled = new SpannableString(plan.text);
        spans.bullet = new AlphaColorSpan(ink);
        int bulletEnd = plan.bulletEnd;
        if (bulletEnd > 0) styled.setSpan(spans.bullet, 0, bulletEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        int[][] dotSpans = plan.dotSpans;
        for (int dot = 0; dot < WorkingIndicator.DOT_COUNT; dot++) {
            // A label without the ASCII dot run keeps unattached spans rather than crashing.
            spans.dots[dot] = new AlphaColorSpan(ink);
            if (dot >= dotSpans.length) continue;
            styled.setSpan(spans.dots[dot], dotSpans[dot][0], dotSpans[dot][1],
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        view.setTextColor(ink);
        view.setText(styled, TextView.BufferType.SPANNABLE);
        spans.line = plan.text;
        spans.ink = ink;
    }

    /** Shows or hides one lane's working line in ink. */
    private void updateWorking(PaneViews article) {
        if (article == null || article.working == null) return;
        article.workingRow.setVisibility(View.GONE);
        article.state.setVisibility(View.GONE);
    }

    private void drawWorkingFrame(TextView view, WorkingSpans spans, float frame, boolean still) {
        if (view == null || spans.bullet == null) return;
        boolean changed = spans.bullet.setAlpha(WorkingIndicator.bulletAlpha(frame, still));
        for (int dot = 0; dot < WorkingIndicator.DOT_COUNT; dot++) {
            changed |= spans.dots[dot].setAlpha(
                    WorkingIndicator.trailingAlpha(frame, dot, still));
        }
        if (changed) view.invalidate();
    }

    private void drawWorkingFrame(PaneViews article, float frame, boolean still) {
        drawWorkingFrame(article.working, article.workingSpans, frame, still);
    }

    private void stopWorkingAnimation() {
        if (workingAnimator != null && workingAnimator.isStarted()) workingAnimator.cancel();
        for (int i = 0; i < animatedWorking.size(); i++) {
            drawWorkingFrame(animatedWorking.get(i), 0f, true);
        }
        drawWorkingFrame(expandedState, expandedWorkingSpans, 0f, true);
        animatedWorking.clear();
        expandedWorkingAnimated = false;
    }

    /** Only visible live lines receive frames; scrolling and layout changes resync the list. */
    private void syncWorkingAnimation() {
        stopWorkingAnimation();
    }

    private boolean setQuestionHeadline(QuestionHeadlineView view, String fullText) {
        String prefix = getString(R.string.you_asked, "");
        String formatted = QuestionHeadline.formatHeadline(fullText, prefix);
        return view.setHeadline(formatted, () -> styleQuestionHeadline(formatted, prefix));
    }

    private CharSequence styleQuestionHeadline(String formatted, String prefix) {
        SpannableStringBuilder styled = new SpannableStringBuilder(formatted);
        int prefixEnd = QuestionHeadline.prefixLength(formatted, prefix);
        if (prefixEnd > 0) {
            styled.setSpan(new TypefaceSpan(typography.face(TypeConfig.FACE_SUBHEAD_SEMIBOLD)),
                    0, prefixEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            styled.setSpan(questionPrefixSize(), 0, prefixEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return styled;
    }

    private AbsoluteSizeSpan questionPrefixSize() {
        if (!typography.readerEnabled()) return new AbsoluteSizeSpan(typography.labelSp(), true);
        int pixels = Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP,
                typography.labelSp(), getResources().getDisplayMetrics()));
        return new AbsoluteSizeSpan(pixels);
    }

    private TextView historyQuestionHeadline(String text) {
        QuestionHeadlineView view = new QuestionHeadlineView(this);
        view.setTextColor(themeColor(R.color.newspaper_ink));
        configureQuestionHeadline(view);
        setQuestionHeadline(view, text);
        return view;
    }

    private void configureQuestionHeadline(QuestionHeadlineView view) {
        int baseSp = landscapeLayout ? typography.headingSp() : QuestionHeadline.baseSp(coverMode);
        int minLines = landscapeLayout ? 1 : QuestionHeadline.minLines(coverMode);
        int maxLines = landscapeLayout ? 2 : QuestionHeadline.maxLines(coverMode);
        view.configure(baseSp, QuestionHeadline.floorSp(coverMode),
                minLines, maxLines, dp(landscapeLayout ? 28 : 48), sizeSp -> {
                    typography.headline(view, sizeSp);
                    typography.applyLineHeight(view, sizeSp, QuestionHeadline.LEADING);
                    if (typography.readerEnabled()) readerTextStyle.apply(view);
                });
    }

    private void revealCoverQuestion() {
        if (!coverMode || resultsScroll == null) return;
        String requestedHeadline = latestQuestion;
        int scheduledScrollY = resultsScroll.getScrollY();
        resultsScroll.post(() -> {
            if (!visible || quitting || !requestedHeadline.equals(latestQuestion)
                    || resultsScroll.getScrollY() != scheduledScrollY
                    || findDockAccessibilityFocus(bottomDock) != null
                    || question.getVisibility() != View.VISIBLE
                    || !coverCancelledAnswerId.isEmpty()) return;
            int top = Math.max(0, yInScrollContent(question));
            int next = CoverScreenPolicy.keepHeadlineVisible(
                    resultsScroll.getScrollY(), 0, top, true, true);
            if (next != resultsScroll.getScrollY()) resultsScroll.scrollTo(0, next);
            setHeaderCollapse(resultsScroll.getScrollY());
        });
    }

    private int compactValidationError;

    private void clearCompactValidationError() {
        if (compactValidationError == 0) return;
        if (getString(compactValidationError).contentEquals(error.getText())) error.setText("");
        compactValidationError = 0;
        applyErrorView();
    }

    private void syncErrorVisibility() {
        if (error == null) return;
        if (compactValidationError != 0) {
            String validation = getString(compactValidationError);
            if (TextUtils.isEmpty(error.getText())) {
                setIfChanged(error, validation);
            } else if (!validation.contentEquals(error.getText())) {
                compactValidationError = 0;
            }
        }
        boolean shownInRecovery = resetAskCopy != null && resetAskCopy.getVisibility() == View.VISIBLE
                && getString(R.string.answer_ack_uncertain).contentEquals(error.getText());
        error.setVisibility(TextUtils.isEmpty(error.getText()) || shownInRecovery ? View.GONE : View.VISIBLE);
    }

    private void setMainStatus(String text) {
        if (isAnswerProgressStatus(text)) {
            text = DesignTokens.active != null && isAnsweringStatus(text)
                    ? getString(R.string.lane_answering) : getString(R.string.ready_to_ask);
        }
        setIfChanged(status, text);
        refreshFrontPageMasthead();
        applyTone(status);
        if (coverMode) applyCoverSpacePolicy();
        if (expandedStatus != null) {
            setIfChanged(expandedStatus, text);
            applyTone(expandedStatus);
        }
    }

    private boolean isAnsweringStatus(String text) {
        String value = text == null ? "" : text.trim();
        return value.equals(getString(R.string.streaming)) || value.equals(getString(R.string.thinking));
    }

    private boolean isAnswerProgressStatus(String text) {
        String value = text == null ? "" : text.trim();
        return value.equals(getString(R.string.streaming)) || value.equals(getString(R.string.thinking))
                || value.equals(getString(R.string.answer_done))
                || value.equals(getString(R.string.answer_stopped))
                || value.equals(getString(R.string.stopping));
    }

    private void updateCompactLaneStatus() {
        if (compactLaneStatus != null) {
            Map<String, String> states = new HashMap<>();
            for (String pane : paneOrder) {
                PaneViews article = paneViews.get(pane);
                if (article != null) states.put(pane, article.state.getText().toString());
            }
            String notAsked = getString(R.string.not_asked_this_time);
            String checking = getString(R.string.checking);
            String phone = CompactHeaderStatus.selectedState(
                    paneOrder, states, false, notAsked, checking);
            String pc = CompactHeaderStatus.selectedState(
                    paneOrder, states, true, notAsked, checking);
            setIfChanged(compactLaneStatus, CompactHeaderStatus.line(
                    getString(R.string.phone_heading), phone,
                    pcWords(R.string.gpu_heading), pc,
                    pcWords(R.string.gpu_paused)));
        }
        refreshCover();
    }

    private static void setPlainAnswer(TextView view, String text) {
        // The next model answer must be styled even if its raw text matches an older one.
        view.setTag(null);
        setIfChanged(view, text);
    }

    private void setMarkdownAnswer(TextView view, String raw) {
        setMarkdownText(view, raw, true);
    }

    private void setMarkdownText(TextView view, String raw, boolean answer) {
        setMarkdownText(view, raw, answer, false);
    }

    private static boolean provisionalAnswer(TextView view) {
        Object tag = view.getTag();
        return tag instanceof AnswerRenderState && ((AnswerRenderState) tag).provisional;
    }

    private boolean setMarkdownText(TextView view, String raw, boolean answer, boolean provisional) {
        return setMarkdownText(view, raw, answer, provisional, true);
    }

    private boolean setMarkdownText(TextView view, String raw, boolean answer, boolean provisional,
                                    boolean answerStart) {
        if (!AnswerRenderState.needsRender(view.getTag(), raw, provisional, answerStart)) return false;
        if (typography.readerEnabled()) readerTextStyle.apply(view);
        view.setText(AnswerMarkdown.render(raw, view.getPaint(), typography, answer, provisional, answerStart));
        view.setTag(new AnswerRenderState(raw, provisional, answerStart));
        return true;
    }

    private void restoreFailedDraftIfUntouched() {
        if (clearedDraftRevision < 0 || draftRevision != clearedDraftRevision
                || prompt.length() != 0 || !clearedDraft.equals(typedQuestion(latestQuestion))) return;
        for (String pane : paneNames(snapshot)) {
            if (failedForQuestion(pane, answerOf(snapshot, pane))) {
                prompt.setText(clearedDraft);
                prompt.setSelection(prompt.length());
                clearedDraftRevision = -1;
                clearedDraft = "";
                return;
            }
        }
    }

    /**
     * The computer's main worker is talking to the phone (main_live, not just an extra lane) and
     * has a model up: state "ready" or "busy" answering. Copying or loading a model is warmup,
     * not a stall. ("gpu.ready" alone is false while busy, so it would hide a mid-answer stall.)
     */
    private static boolean gpuLaneReady(JSONObject data) {
        JSONObject gpu = data == null ? null : data.optJSONObject("gpu");
        JSONObject link = gpu == null ? null : gpu.optJSONObject("link");
        JSONObject pc = link == null ? null : link.optJSONObject("pc");
        return pc != null && GpuLaneReadiness.ready(pc.optBoolean("main_live", pc.optBoolean("live")),
                pc.isNull("state") ? null : pc.optString("state", null));
    }

    private boolean gpuCanQueue(JSONObject gpu) {
        JSONObject link = gpu == null ? null : gpu.optJSONObject("link");
        return link != null && link.optJSONObject("pc") != null;
    }

    private boolean computerLinkLive(JSONObject data) {
        return LaneSelection.computerConnected(cableConnected, awaitingReplugSnapshot,
                computerHeartbeatLive(data));
    }

    private boolean computerHeartbeatLive(JSONObject data) {
        JSONObject gpu = data == null ? null : data.optJSONObject("gpu");
        JSONObject link = gpu == null ? null : gpu.optJSONObject("link");
        JSONObject pc = link == null ? null : link.optJSONObject("pc");
        return PcHeartbeat.liveOrInGrace(pc != null, pc != null && pc.optBoolean("live"),
                lastPcLiveAtMs, SystemClock.elapsedRealtime(), LINK_STATUS_HOLD_MS);
    }

    private void updateButtons() {
        JSONObject gpu = snapshot == null ? null : snapshot.optJSONObject("gpu");
        boolean running = composerStop();
        boolean waitingForId = awaitingAnswerId();
        boolean computerConnected = computerLinkLive(snapshot);
        boolean canAsk = snapshot != null && (!computerConnected || anyReadyPane(true));
        boolean ambiguous = askRecovery.unresolved();
        send.setVisibility(offline || running || ambiguous ? View.GONE : View.VISIBLE);
        stop.setVisibility(!offline && running ? View.VISIBLE : View.GONE);
        reconnect.setVisibility(offline ? View.VISIBLE : View.GONE);
        send.setEnabled(reachable && !isBusy() && !quitting && !running && !waitingForId
                && !ambiguous && !pairingPending && canAsk);
        stop.setEnabled(reachable && !isBusy() && !quitting && running);
        phoneConnection.updateReconnectButton(reconnect, offline, polling, isBusy());
        resetAsk.setVisibility(ambiguous ? View.VISIBLE : View.GONE);
        resetAskCopy.setVisibility(ambiguous ? View.VISIBLE : View.GONE);
        resetAsk.setEnabled(ambiguous && !isBusy() && !quitting);
        JSONObject link = gpu == null ? null : gpu.optJSONObject("link");
        boolean pairingPending = link != null && link.optJSONObject("pending") != null;
        boolean validPairing = pairingPending && !pairingTimedOut
                && rejectedPairingCode.isEmpty() && pairingCode != null
                && PairingPrompt.validCode(pairingCode.getText().toString());
        allow.setEnabled(reachable && !isBusy() && !quitting && validPairing);
        deny.setEnabled(reachable && !isBusy() && !quitting && validPairing);
        reopen.setEnabled(reachable && !isBusy() && !quitting);
        boolean retryable = false;
        boolean retryReady = false;
        List<String> failed = new ArrayList<>();
        for (String pane : paneNames(snapshot)) {
            if (LaneSelection.participates(pane, computerConnected)
                    && retryablePane(pane, answerOf(snapshot, pane))) failed.add(pane);
        }
        for (String pane : RetryControls.pageRetryLanes(
                laneSelection.selected(paneNames(snapshot), readyPanes(snapshot)), failed)) {
            JSONObject view = paneOf(snapshot, pane);
            retryable = true;
            if ("gpu".equals(pane) ? gpuCanQueue(view)
                    : view != null && view.optBoolean("ready")) retryReady = true;
        }
        retry.setVisibility(retryable ? View.VISIBLE : View.GONE);
        retry.setEnabled(reachable && !isBusy() && !quitting && !running && retryReady);
        styleErrorButton(retry, retryable);
        for (Map.Entry<String, Button> entry : laneRetryButtons.entrySet()) {
            Button laneRetry = entry.getValue();
            laneRetry.setEnabled(laneRetry.getVisibility() == View.VISIBLE
                    && LaneSelection.participates(entry.getKey(), computerConnected)
                    && RetryControls.laneEnabled(entry.getKey(), cableConnected,
                    Boolean.TRUE.equals(laneRetryReady.get(entry.getKey())),
                    reachable, isBusy(), quitting));
        }
        syncLedgerRetries();
        applyComposerState();
        applyErrorView();
        renderComposerNotice();
        syncFocusButtons();
    }

    private boolean failedForQuestion(String pane, JSONObject answer) {
        return answer != null && "failed".equals(answer.optString("state"))
                && !TextUtils.isEmpty(latestQuestion)
                && latestQuestion.equals(answer.optString("question"))
                && latestRequestedPanes.contains(pane)
                && answer.optString("id").equals(latestRequestIds.get(pane));
    }

    private boolean retryablePane(String pane, JSONObject answer) {
        return failedForQuestion(pane, answer) || missingIdExpired(pane);
    }

    private boolean askModels() {
        return askModels(false);
    }

    private boolean askModels(boolean compact) {
        if (followUpAnchor == null || !composeFocus.editing()) {
            return sendQuestion(FollowUpPolicy.resolve(prompt.getText().toString(),
                    typedQuestion(lastSubmittedQuestion)), false, compact);
        }
        String typed = prompt.getText().toString().trim();
        if (typed.isEmpty() || typed.getBytes(StandardCharsets.UTF_8).length > 4096) {
            return sendQuestion(typed, false, compact);
        }
        FollowUpPreparation.Draft draft = currentFollowUpDraft();
        FollowUpPreparation.Request pending = FOLLOW_UP_PREPARATION.pending();
        if (pending != null && pending.draft().equals(draft)) return true;
        HistoryStore.Issue anchor = followUpAnchor;
        if (followUpSource == FollowUpContext.Source.NOTEBOOK) flushPendingNoteSave();
        List<NotebookStore.Note> notes = followUpSource == FollowUpContext.Source.NOTEBOOK
                ? notebookStore.notes(followUpNotebookId) : Collections.emptyList();
        List<HistoryStore.Issue> issues = historyStore.list();
        FOLLOW_UP_PREPARATION.start(new FollowUpPreparation.Request(draft, anchor, compact), () -> {
            TurnMemory memory = openTurnMemory();
            String wire = memory != null
                    ? memory.pack(typed, draft.source(), anchor, draft.pane(), issues, draft.notebook(), notes)
                    : FollowUpContext.pack(typed, draft.source(), anchor, draft.pane(),
                            issues, draft.notebook(), notes);
            return new FollowUpPreparation.Packed(wire, FollowUpContext.askedEarlier(typed, anchor, issues));
        });
        deliverFollowUpPack();
        return true;
    }

    private FollowUpPreparation.Draft currentFollowUpDraft() {
        return followUpAnchor == null ? null : new FollowUpPreparation.Draft(draftRevision,
                prompt.getText().toString().trim(), followUpAnchor.id,
                followUpSource, followUpPane, followUpNotebookId);
    }

    private void deliverFollowUpPack() {
        if (visible && resumed && followUpConnectionChecked && composeFocus.editing()
                && !recreating && !isFinishing() && !isDestroyed()) {
            FOLLOW_UP_PREPARATION.attach(followUpPackListener);
        }
    }

    private void finishFollowUpPack(FollowUpPreparation.Request request, FollowUpPreparation.Packed packed,
                                    Throwable failure) {
        FollowUpPreparation.Draft draft = request.draft();
        if (!draft.equals(currentFollowUpDraft())) return;
        if (failure != null) {
            showFocusSendError(getString(R.string.compose_not_sent));
            return;
        }
        String wire = packed.wire();
        boolean sent = sendQuestion(wire, false, request.compact(),
                new FollowUpSubmission(wire, draft.typed(), draft.anchorId()));
        if (sent) {
            if (packed.askedEarlier()) {
                showTextNotice(getWindow(), getString(R.string.follow_up_asked_earlier),
                        Toast.LENGTH_LONG, false);
            }
            closeComposeFocus(true);
        } else {
            showComposeSendRefusal();
        }
    }

    private void retryFailed() {
        // The page-level Retry must use the same safer, ID-bound path for garbage.
        Map<String, Boolean> ready = readyPanes(snapshot);
        for (String pane : LaneSelection.participatingPanes(
                laneSelection.selected(paneNames(snapshot), ready), computerLinkLive(snapshot))) {
            JSONObject answer = answerOf(snapshot, pane);
            if (Boolean.TRUE.equals(ready.get(pane)) && failedForQuestion(pane, answer)
                    && (laneHealth.garbled(pane, answer.optString("id"))
                    || "garbled".equals(answer.optString("error"))
                    || AnswerGuard.reason(answer.optString("text")) != null)) {
                retryLane(pane, false);
                return;
            }
        }
        String typed = FollowUpPolicy.originalQuestion(
                typedQuestion(latestQuestion), typedQuestion(lastSubmittedQuestion));
        FollowUpSubmission followUp = latestFollowUp != null && latestFollowUp.matches(latestQuestion)
                ? latestFollowUp : null;
        sendQuestion(followUp == null ? typed : followUp.wire(), true, false, followUp);
    }

    private NotebookStore.Notebook ensureHomeNotebook() {
        return HomeNotebook.ensure(notebookStore, notebookChats, notebookMemory, notebookCorrections,
                getString(R.string.notebook_home_title), System.currentTimeMillis());
    }

    private boolean sendQuestion(String text, boolean failedOnly) {
        return sendQuestion(text, failedOnly, false);
    }

    private boolean sendQuestion(String text, boolean failedOnly, boolean compact) {
        return sendQuestion(text, failedOnly, compact, null);
    }

    private boolean sendQuestion(String text, boolean failedOnly, boolean compact,
                                 FollowUpSubmission followUp) {
        if (snapshot == null || !reachable || isBusy() || quitting || pairingPending
                || askRecovery.unresolved() || awaitingAnswerId()) return false;
        int validationError = text.isEmpty() ? R.string.enter_question
                : text.getBytes(StandardCharsets.UTF_8).length > 4096 ? R.string.question_too_long : 0;
        if (validationError != 0) {
            if (compact) {
                compactValidationError = validationError;
                applyErrorView();
            } else {
                error.setText(validationError);
            }
            return false;
        }
        if (composerStop()) return false;
        List<String> ordered = paneNames(snapshot);
        boolean computerConnected = computerLinkLive(snapshot);
        LaneSelection.SendPlan plan = laneSelection.planSend(ordered, readyPanes(snapshot),
                computerConnected, failedOnly, pane -> {
                    JSONObject answer = answerOf(snapshot, pane);
                    return !blockingOpen(pane, answer) && (!failedOnly || retryablePane(pane, answer));
                });
        if (plan.missingComputerExtra() != null) {
            String pane = plan.missingComputerExtra();
            error.setText(getString(R.string.selected_model_unavailable,
                    modelLabel(pane, paneOf(snapshot, pane))));
            applyErrorView();
            return false;
        }
        if (plan.panes().isEmpty()) {
            int message = !computerConnected && !failedOnly ? R.string.no_phone_model_to_send
                    : plan.hasSelection() ? R.string.connect_to_send : R.string.turn_on_model_to_send;
            error.setText(message);
            applyErrorView();
            return false;
        }
        boolean notesPageOpen = notesPageRoot != null;
        NotebookStore.Notebook home = notesPageOpen ? null : ensureHomeNotebook();
        String notebookId = HomeNotebook.targetForAsk(notesPageOpen, activeNotebookId, home);
        int requestVersion = snapshot.optInt("request_id_version", 0);
        String requestEpoch = snapshot.optString("request_id_epoch", "");
        Map<String, Object> fields = AskRequestBody.build(text, followUp, plan.panes(),
                requestVersion, requestEpoch, UUID::randomUUID);
        if (followUp == null) {
            String context = AskPayload.fields(text, requestVersion, requestEpoch,
                    notebookMemory, notebookCorrections, notebookId).get("notebook_context");
            if (context != null) fields.put("notebook_context", context);
        }
        JSONObject body = new JSONObject(fields);
        boolean sent = sendAction(body, text, SystemClock.elapsedRealtime(), failedOnly, null, followUp, notebookId);
        if (sent) clearCompactValidationError();
        return sent;
    }


    /** Cover Retry sizing depends on coverMode, which is set after setupNewspaper(). */
    private void applyLaneRetryMetrics(Button button) {
        typography.retry(button);
        int verticalPadding = dp(CoverScreenPolicy.laneRetryVerticalPaddingDp(coverMode));
        button.setPadding(dp(Space.S), verticalPadding, dp(Space.S), verticalPadding);
        int minHeight = dp(CoverScreenPolicy.laneRetryMinHeightDp(coverMode));
        button.setMinHeight(minHeight);
        button.setMinimumHeight(minHeight);
    }

    private void addLaneRetryButton(String pane, LinearLayout card, View stateRow) {
        Button button = outlineButton(getString(R.string.lane_retry)); // 0.5dp dark-gray frame
        applyLaneRetryMetrics(button);
        button.setSingleLine(false);
        button.setEllipsize(null);
        button.setVisibility(View.GONE);
        button.setOnClickListener(view -> retryLane(pane, false));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(CoverScreenPolicy.RETRY_TOP_MARGIN_DP);
        // Keep the action next to its state on every card. A long answer must not bury Retry.
        card.addView(button, LaneCardLayout.retryInsertIndex(
                card.indexOfChild(stateRow), card.getChildCount()), params);
        laneRetryButtons.put(pane, button);
    }

    /** Show Retry on a lane that is stuck, paused, failed, stopped or finished; retry once by itself. */
    private void updateLaneRetry(JSONObject data) {
        long now = SystemClock.elapsedRealtime();
        laneHealth.observeCable(cableConnected, now);
        Map<String, Boolean> ready = readyPanes(data);
        boolean computerConnected = computerLinkLive(data);
        String autoPane = null;
        String cancelledCoverAnswer = "";
        for (Map.Entry<String, Button> entry : laneRetryButtons.entrySet()) {
            String pane = entry.getKey();
            Button button = entry.getValue();
            JSONObject answer = answerOf(data, pane);
            String id = answer == null ? "" : answer.optString("id");
            // Retry follows the same answer that the card shows, including a stopped lane.
            boolean tracked = !id.isEmpty() && answerShown(pane, answer);
            if (!tracked) {
                positionStoppedRetry(pane, button, false);
                laneHealth.observe(pane, "", "", null, 0, "", false, now);
                laneRetryReady.remove(pane);
                button.setVisibility(View.GONE);
                continue;
            }
            // Send may queue on a paired computer that is still warming, but health and Retry
            // need the lane actually ready, so a warmup is never read as a stall.
            boolean canQueue = Boolean.TRUE.equals(ready.get(pane));
            boolean laneReady = canQueue && (!"gpu".equals(pane) || gpuLaneReady(data));
            laneRetryReady.put(pane, laneReady);
            String question = answer.optString("question");
            LaneHealth.Verdict verdict = laneHealth.observe(pane, id, answer.optString("state"),
                    answer.optString("error"), answer.optLong("bytes", answer.optString("text").length()),
                    answer.optString("text"), question, laneReady, now);
            PaneViews article = paneViews.get(pane);
            boolean repeatedAnswer = verdict.status == LaneHealth.Status.DONE && article != null
                    && id.equals(article.renderedAnswerId) && article.repeatsParentAnswer;
            if (!verdict.retryVisible && !repeatedAnswer) {
                positionStoppedRetry(pane, button, false);
                button.setVisibility(View.GONE);
                continue;
            }
            if (coverMode && mountedPanes.contains(pane)
                    && verdict.status == LaneHealth.Status.CANCELLED) {
                cancelledCoverAnswer = id;
                if (!id.equals(coverCancelledAnswerId)) {
                    pendingCoverRetryReveal = button;
                    pendingCoverRetryScrollY = resultsScroll.getScrollY();
                }
            }
            boolean stopped = verdict.status == LaneHealth.Status.CANCELLED;
            positionStoppedRetry(pane, button, stopped);
            button.setVisibility(View.VISIBLE);
            setIfChanged(button, getString(verdict.garbled ? R.string.answer_garbled
                    : verdict.status == LaneHealth.Status.STUCK
                    ? R.string.lane_retry_stuck : stopped ? R.string.lane_retry_stopped : R.string.lane_retry));
            String model = article == null || article.modelLabel.isEmpty()
                    ? PaneKeys.fallbackLabel(pane) : article.modelLabel;
            int description = verdict.garbled ? R.string.lane_retry_description_garbled
                    : verdict.status == LaneHealth.Status.STUCK ? R.string.lane_retry_description_stuck
                    : R.string.lane_retry_description;
            button.setContentDescription(getString(description, model));
            styleLaneRetry(button, verdict);
            boolean enabled = LaneSelection.participates(pane, computerConnected)
                    && RetryControls.laneEnabled(pane, cableConnected, laneReady,
                            reachable, isBusy(), quitting);
            button.setEnabled(enabled);
            if (verdict.autoRetryDue && enabled && autoPane == null
                    && !FollowUpPolicy.bareFollowUp(FollowUpPolicy.originalQuestion(
                    typedQuestion(question), typedQuestion(lastSubmittedQuestion)))) {
                autoPane = pane;
            }
        }
        syncLedgerRetries();
        boolean cancelledAnswerChanged = !cancelledCoverAnswer.equals(coverCancelledAnswerId);
        coverCancelledAnswerId = cancelledCoverAnswer;
        if (cancelledAnswerChanged) {
            coverDockFitDirty = true;
            screen.requestLayout();
        }
        if (autoPane != null && !isBusy() && visible) {
            retryLane(autoPane, true);
        }
    }

    private void syncInspectorRetry() {
        if (busInspectorRetry != null) {
            RetryControls.mirrorLaneRetry(busInspectorRetry, laneRetryButtons.get(expandedPane), offline);
        }
    }

    private void syncLedgerRetries() {
        syncInspectorRetry();
        FlipLedgerPageBuilder.syncCoverRetry(flipCoverRetry,
                laneRetryButtons.get(flipCoverPane), offline);
        if (frontScoreboard == null) return;
        Map<String, ScoreboardView.RowRetry> retries = new HashMap<>();
        for (Map.Entry<String, Button> entry : laneRetryButtons.entrySet()) {
            String pane = entry.getKey();
            PaneViews article = paneViews.get(pane);
            Button button = entry.getValue();
            JSONObject answer = answerOf(snapshot, pane);
            boolean stopped = answer != null && "cancelled".equals(answer.optString("state"));
            if (article != null && LedgerRetryPolicy.show(panel, coverMode,
                    article.card.getVisibility() == View.VISIBLE, displayableFoldAnswer(pane),
                    button.getVisibility() == View.VISIBLE, stopped)) {
                retries.put(pane, new ScoreboardView.RowRetry(button.getText().toString(),
                        button.isEnabled()));
            }
        }
        frontScoreboard.setRowRetries(retries);
    }

    private void positionStoppedRetry(String pane, Button button, boolean stopped) {
        PaneViews article = paneViews.get(pane);
        if (article == null) return;
        boolean inline = stopped && getResources().getConfiguration().fontScale < 1.3f;
        ViewGroup target = inline ? article.titleRow : article.card;
        if (button.getParent() == target) return;
        detach(button);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                inline ? LinearLayout.LayoutParams.WRAP_CONTENT : LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        if (inline) {
            // Louis: the stopped lane's Retry sits at the leftmost part inside the frame.
            params.rightMargin = dp(Space.S);
            article.titleRow.addView(button, 0, params);
        } else {
            params.topMargin = dp(CoverScreenPolicy.RETRY_TOP_MARGIN_DP);
            article.card.addView(button, article.card.indexOfChild(article.recoveryPrompt) + 1, params);
        }
    }

    /**
     * Rerun one lane's current question. The phone refuses a Retry whose expected answer ID is no
     * longer the lane's latest, so a double tap or a replayed request cannot cancel a fresh answer.
     */
    private void retryLane(String pane, boolean automatic) {
        if (snapshot == null || !reachable || isBusy() || quitting
                || !LaneSelection.participates(pane, computerLinkLive(snapshot))) return;
        JSONObject answer = answerOf(snapshot, pane);
        if (answer == null || answer.optString("id").isEmpty()) return;
        String oldId = answer.optString("id");
        String question = answer.optString("question");
        if (automatic && FollowUpPolicy.bareFollowUp(
                FollowUpPolicy.originalQuestion(typedQuestion(question),
                        typedQuestion(lastSubmittedQuestion)))) return;
        JSONObject body = action("retry");
        try {
            body.put("pane", pane);
            body.put("id", oldId);
            if (laneHealth.garbled(pane, oldId) || "garbled".equals(answer.optString("error"))
                    || AnswerGuard.reason(answer.optString("text")) != null) body.put("safe", 1);
        } catch (JSONException impossible) {
            throw new AssertionError(impossible);
        }
        stopWaitingForId = false;
        if (latestRequestedPanes.isEmpty()) {
            String requestId = answer.optString("request_id", "");
            double asked = answer.optDouble("asked", latestAskedSeconds);
            for (String sibling : paneNames(snapshot)) {
                JSONObject displayed = answerOf(snapshot, sibling);
                if (displayed == null || (!sibling.equals(pane) && !AskRecoveryPolicy.retrySibling(
                        requestId, question, asked, displayed.optString("request_id", ""),
                        displayed.optString("question"), displayed.optDouble("asked", 0)))) continue;
                String id = displayed.optString("id");
                if (!id.isEmpty()) {
                    latestRequestedPanes.add(sibling);
                    latestRequestIds.put(sibling, id);
                }
            }
        }
        laneRetryRebind.put(pane, question);
        laneRetryStarts.put(pane, SystemClock.elapsedRealtime());
        retriedPreviousIds.put(pane, oldId);
        saveLatestRequest();
        String actionFailed = getString(R.string.action_failed);
        String automaticQuestion = automatic ? question : null;
        laneActionGeneration++;
        long cableGeneration = CABLE_SNAPSHOTS.generation();
        ACTION_LANE.submit(() -> {
            try {
                return new LaneAction(pane, oldId, automaticQuestion, SEND_CLIENT.post(body),
                        null, false, false, cableGeneration);
            } catch (IOException | JSONException failure) {
                boolean definite = failure instanceof AiClient.ApiException api && api.status < 500;
                return new LaneAction(pane, oldId, automaticQuestion, null,
                        definite ? failure.getMessage() : actionFailed, definite, false, cableGeneration);
            }
        });
        handler.removeCallbacks(poll);
        setIfChanged(error, pairingFailure.errorLine(answerProblem()));
        updateButtons();
    }

    private void stopAnswers() {
        if (snapshot == null || !reachable || isBusy() || quitting) return;
        for (String pane : paneNames(snapshot)) {
            JSONObject answer = answerOf(snapshot, pane);
            if (answer != null && answerShown(pane, answer)) {
                laneHealth.stopAutomaticRetry(pane, answer.optString("id"));
            }
        }
        List<String> seenIds = openAnswerIds(snapshot);
        Map<String, String> seenStates = openAnswerStates(snapshot);
        stopWaitingForId = false;
        String actionFailed = getString(R.string.action_failed);
        String stopFailed = getString(R.string.stop_failed);
        laneActionGeneration++;
        long cableGeneration = CABLE_SNAPSHOTS.generation();
        ACTION_LANE.submit(() -> stopOnService(seenIds, seenStates, actionFailed, stopFailed,
                cableGeneration));
        handler.removeCallbacks(poll);
        updateButtons();
    }

    private static LaneAction stopOnService(List<String> ids, Map<String, String> states,
            String actionFailed, String stopFailed, long cableGeneration) {
        JSONObject updated = null;
        String problem = null;
        if (ids.isEmpty()) {
            try {
                updated = SEND_CLIENT.getSnapshot();
                ids = openAnswerIds(updated);
                states = openAnswerStates(updated);
            } catch (IOException | JSONException failure) {
                problem = actionFailed;
            }
        }
        if (!ids.isEmpty()) {
            try {
                updated = cancelOpenAnswers(SEND_CLIENT, ids, states);
            } catch (IOException | JSONException failure) {
                problem = stopFailed;
            }
            try {
                updated = SEND_CLIENT.getSnapshot();
                // A cancel refused because the answer just finished is not a failed Stop.
                if (problem != null && !updated.optBoolean("locked")
                        && !StopPolicy.stillRunning(ids, openAnswerIds(updated))) {
                    problem = null;
                }
            } catch (IOException | JSONException failure) {
                if (updated == null && problem == null) problem = actionFailed;
            }
        }
        boolean noIdYet = problem == null && usableAnswerSnapshot(updated)
                && StopPolicy.hasOpenWithoutId(openAnswerIdsByPane(updated));
        return new LaneAction(null, null, null, updated, problem, false, noIdYet, cableGeneration);
    }

    private void onLaneAction(long token, LaneAction outcome, Throwable failure) {
        if (!visible || isDestroyed() || !ACTION_LANE.consume(token)) return;
        if (failure != null) {
            if (quitting) return;
            setIfChanged(error, getString(R.string.action_failed));
            updateButtons();
            schedule(2000);
            return;
        }
        String pane = outcome.retryPane();
        boolean retrying = pane != null;
        if (retrying && outcome.automaticQuestion() != null) {
            laneHealth.markAutoRetried(pane, outcome.automaticQuestion());
        }
        if (retrying && outcome.definiteFailure()) {
            laneRetryRebind.remove(pane);
            laneRetryStarts.remove(pane);
            retriedPreviousIds.remove(pane, outcome.previousId());
            saveLatestRequest();
        }
        if (quitting) return;
        boolean fresh = CABLE_SNAPSHOTS.accepts(outcome.cableGeneration());
        stopWaitingForId = outcome.waitingForId();
        if (outcome.snapshot() != null) {
            if (retrying) laneHealth.markRetried(pane);
            if (fresh) {
                reachable = true;
                showSnapshot(outcome.snapshot());
            }
        } else if (!retrying) {
            setMainStatus(getString(R.string.checking_connection));
        }
        if (outcome.problem() != null) {
            setIfChanged(error, retrying
                    ? pairingFailure.errorLine(answerProblem(), outcome.problem()) : outcome.problem());
            if (retrying) renderStatus();
        }
        updateButtons();
        long delay = outcome.problem() != null ? (outcome.automaticQuestion() != null ? 5000 : 2000)
                : outcome.waitingForId() ? 500 : 0;
        schedule(fresh ? delay : 0);
    }

    private void confirmQuit() {
        showAlert(new AlertDialog.Builder(this, R.style.LinkDialogTheme)
                .setTitle(R.string.quit_confirm_title)
                .setMessage(R.string.quit_confirm_message)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.quit_action, (dialog, which) -> quitActivity()));
    }

    private static List<String> openAnswerIds(JSONObject data) {
        Map<String, String> byPane = new HashMap<>();
        for (String pane : paneNames(data)) {
            JSONObject answer = answerOf(data, pane);
            if (open(answer)) byPane.put(pane, answer.optString("id"));
        }
        return PaneKeys.uniqueOpenIds(paneNames(data), byPane);
    }

    private static List<String> openAnswerIdsByPane(JSONObject data) {
        List<String> ids = new ArrayList<>();
        for (String pane : paneNames(data)) {
            JSONObject answer = answerOf(data, pane);
            if (open(answer)) ids.add(answer.optString("id"));
        }
        return ids;
    }

    private static boolean usableAnswerSnapshot(JSONObject data) {
        return data != null && !data.optBoolean("locked")
                && data.optJSONObject("phone") != null && data.optJSONObject("gpu") != null;
    }

    private static Map<String, String> openAnswerStates(JSONObject data) {
        Map<String, String> states = new HashMap<>();
        for (String pane : paneNames(data)) {
            JSONObject answer = answerOf(data, pane);
            if (open(answer) && !answer.optString("id").isEmpty()) {
                states.put(answer.optString("id"), answer.optString("state"));
            }
        }
        return states;
    }

    private static boolean hasOpenAnswer(JSONObject data) {
        for (String pane : paneNames(data)) {
            if (open(answerOf(data, pane))) return true;
        }
        return false;
    }

    private static JSONObject cancelOpenAnswers(AiClient client, List<String> ids,
            Map<String, String> states)
            throws IOException, JSONException {
        try {
            // The current service flags every lane before releasing the phone decoder.
            return client.post(cancelBody(ids));
        } catch (AiClient.ApiException failure) {
            if (!StopPolicy.legacyBulkUnsupported(failure.status, failure.getMessage())) {
                throw failure;
            }
            // Older phone hosts accept one ID at a time. Stop waiting lanes first so
            // ending the active answer does not immediately start the next pool lane.
            JSONObject updated = null;
            IOException firstFailure = null;
            for (String id : StopPolicy.waitingFirst(ids, states)) {
                try {
                    updated = client.post(cancelOneBody(id));
                } catch (IOException | JSONException singleFailure) {
                    if (firstFailure == null) {
                        firstFailure = new IOException("Could not stop every answer", singleFailure);
                    }
                }
            }
            if (firstFailure != null) throw firstFailure;
            return updated;
        }
    }

    private void quitActivity() {
        if (quitting) return;
        quitting = true;
        stopWaitingForId = false;
        handler.removeCallbacks(poll);
        updateButtons();
        quitProgressDialog = new AlertDialog.Builder(this, R.style.LinkDialogTheme)
                .setMessage(R.string.quit_stopping)
                .setCancelable(false)
                .create();
        quitProgressDialog.setCanceledOnTouchOutside(false);
        quitProgressDialog.show();
        typography.defaults(quitProgressDialog.getWindow().getDecorView());
        applyPaletteToAlert(quitProgressDialog);
        JSONObject lastSeen = snapshot;
        boolean answerActionPending = ACTION_LANE.busy();
        ExecutorService quitNetwork = answerActionPending ? ANSWER_NETWORK : network;
        AiClient quitClient = answerActionPending ? SEND_CLIENT : client;
        quitNetwork.execute(() -> {
            JSONObject latest = null;
            try {
                latest = quitClient.getSnapshot();
            } catch (IOException | JSONException ignored) {
                // A disconnected service leaves only the IDs visible before Quit.
            }
            // An old screen snapshot can supply IDs, but cannot prove that a new Send ended.
            boolean beforeFresh = usableAnswerSnapshot(latest);
            JSONObject targets = beforeFresh ? latest : lastSeen;
            boolean beforeUsable = usableAnswerSnapshot(targets);
            boolean openBefore = beforeUsable && hasOpenAnswer(targets);
            List<String> ids = beforeUsable ? openAnswerIds(targets) : new ArrayList<>();
            Map<String, String> states = beforeUsable
                    ? openAnswerStates(targets) : new HashMap<>();
            JSONObject updated = null;
            if (!ids.isEmpty()) {
                try {
                    updated = cancelOpenAnswers(quitClient, ids, states);
                } catch (IOException | JSONException ignored) {
                    // The final snapshot decides whether any answer is still open.
                }
            }
            JSONObject afterCancel = updated;
            if (openBefore || !beforeFresh) {
                try {
                    afterCancel = quitClient.getSnapshot();
                } catch (IOException | JSONException ignored) {
                    // A cancel response may still show that every answer stopped.
                }
            }
            JSONObject finalSnapshot = afterCancel;
            boolean finalCancelFailed = !StopPolicy.quitConfirmedStopped(beforeFresh,
                    openBefore, usableAnswerSnapshot(afterCancel), hasOpenAnswer(afterCancel));
            handler.post(() -> {
                if (isDestroyed()) {
                    if (!finalCancelFailed) finishAndRemoveTask();
                    return;
                }
                if (visible && finalSnapshot != null) showSnapshot(finalSnapshot);
                if (quitProgressDialog != null) {
                    quitProgressDialog.dismiss();
                    quitProgressDialog = null;
                }
                if (finalCancelFailed && !isFinishing()) {
                    quitting = false;
                    updateButtons();
                    schedule(0);
                    showAlert(new AlertDialog.Builder(this, R.style.LinkDialogTheme)
                            .setTitle(R.string.quit_still_running_title)
                            .setMessage(R.string.quit_still_running_message)
                            .setPositiveButton(R.string.try_again, (dialog, which) -> quitActivity())
                            .setNegativeButton(R.string.quit_close_app, (dialog, which) -> finishAndRemoveTask()));
                } else finishAndRemoveTask();
            });
        });
    }

    private void pairingAction(String name) {
        JSONObject gpu = snapshot == null ? null : snapshot.optJSONObject("gpu");
        JSONObject link = gpu == null ? null : gpu.optJSONObject("link");
        JSONObject pending = link == null ? null : link.optJSONObject("pending");
        if (pending == null || pairingTimedOut) {
            pairingTimedOut = true;
            showPairingProblem(getString(R.string.pairing_expired), true,
                    R.string.pairing_expired);
            schedule(0);
            return;
        }
        String code = pending.isNull("code") ? "" : pending.optString("code", "");
        if (!PairingPrompt.validCode(code)) {
            showPairingProblem(getString(R.string.pairing_code_missing), false,
                    R.string.pairing_code_missing);
            schedule(0);
            return;
        }
        JSONObject body = action(name);
        try {
            body.put("code", code);
        } catch (JSONException invalid) {
            showPairingProblem(getString(R.string.pairing_confirm_failed), true, 0);
            schedule(0);
            return;
        }
        pairingActionMessage = "";
        pairingActionError = false;
        sendAction(body, null, 0, false);
    }

    private void showPairingProblem(String message, boolean errorTone, int problem) {
        pairingActionMessage = message == null ? "" : message;
        pairingActionError = errorTone;
        lastPairingProblem = problem;
        if (pairing != null && pairing.getVisibility() == View.VISIBLE) {
            setIfChanged(pairingText, pairingActionMessage);
            pairingText.setTextColor(parseHex(errorTone ? palette.error() : palette.ink()));
            pairing.announceForAccessibility(pairingActionMessage);
        } else if (errorTone) {
            setIfChanged(error, pairingActionMessage);
        }
        updateButtons();
    }

    /** The host refused for want of a valid proof: no control key file, or a stale one. */
    private static final class ControlKeyMissing extends IOException {
        /** The refusing snapshot showed a paired computer (the usual case after SEC-01 amendment 2). */
        final boolean pcPaired;

        ControlKeyMissing(boolean pcPaired) {
            super("Pairing key not set up");
            this.pcPaired = pcPaired;
        }
    }

    /** The plain-words key-missing message; the paired-Mac wording only while a computer is paired. */
    private String keyMissingMessage(ControlKeyMissing missing) {
        return getString(AppControl.keyMissingMessage(missing.pcPaired));
    }

    private interface ControlBody {
        JSONObject build(String proof) throws JSONException;
    }

    private static JSONObject withProof(JSONObject body, String proof) throws JSONException {
        if (proof == null) body.remove("proof");
        else body.put("proof", proof);
        return body;
    }

    private static JSONObject controlOf(JSONObject snapshot) {
        JSONObject gpu = snapshot == null ? null : snapshot.optJSONObject("gpu");
        JSONObject link = gpu == null ? null : gpu.optJSONObject("link");
        return link == null ? null : link.optJSONObject("control");
    }

    /**
     * Network thread only, from a tap. Reads the control key file, binds the proof to the
     * latest snapshot challenge and posts. If the challenge had just rotated ("Try again."),
     * it fetches the snapshot and resends once. Without a key the action is still sent without a
     * proof (an older host, the kill switch, or a first pairing while no computer is paired). If
     * the host refuses for want of a valid proof (no key, or a stale key) the app shows the
     * missing-key message.
     */
    private JSONObject postControl(String action, String arg, ControlBody body, JSONObject latest)
            throws IOException, JSONException {
        byte[] key = AppControl.readKey(getFilesDir());
        JSONObject current = latest == null ? client.getSnapshot() : latest;
        for (int attempt = 0; ; attempt++) {
            String challenge = controlChallenge(current);
            String proof = key != null && AppControl.validChallenge(challenge)
                    ? AppControl.proof(key, action, arg, challenge) : null;
            try {
                return client.post(body.build(proof));
            } catch (AiClient.ApiException refused) {
                // No key, or a stale key from an earlier pairing: the same recovery either way.
                if (AppControl.keyRefused(refused.getMessage())) {
                    throw new ControlKeyMissing(pcPairedIn(current));
                }
                if (attempt > 0 || proof == null || !AppControl.stale(refused.getMessage())) {
                    throw refused;
                }
                current = client.getSnapshot();
            }
        }
    }

    /**
     * Info row: one control_check round trip. It only rotates the host's challenge. The row is
     * hidden unless the reachable host advertises control.required (see AppControl.infoRowBefore).
     */
    private void checkPairingControls(Dialog dialog) {
        TextView row = dialog.findViewById(R.id.info_pairing_controls);
        View label = dialog.findViewById(R.id.info_pairing_controls_label_text);
        JSONObject latest = snapshot;
        JSONObject control = controlOf(latest);
        AppControl.InfoRow before = AppControl.infoRowBefore(reachable, control != null,
                control != null && Boolean.TRUE.equals(control.opt("required")));
        showPairingControls(label, row, before);
        if (before == AppControl.InfoRow.HIDDEN) return;
        network.execute(() -> {
            boolean keyPresent = AppControl.readKey(getFilesDir()) != null;
            boolean accepted = false;
            boolean keyRefused = false;
            if (keyPresent && AppControl.validChallenge(controlChallenge(latest))) {
                try {
                    postControl("control_check", "",
                            proof -> withProof(action("control_check"), proof), latest);
                    accepted = true;
                } catch (ControlKeyMissing stale) {
                    keyRefused = true;  // the key file is from an earlier pairing
                } catch (IOException | JSONException | RuntimeException notAccepted) {
                    accepted = false;
                }
            }
            AppControl.InfoRow after = AppControl.infoRowAfter(before, keyPresent, accepted,
                    keyRefused);
            handler.post(() -> {
                if (infoDialog != dialog || !dialog.isShowing()) return;
                showPairingControls(label, row, after);
            });
        });
    }

    private void showPairingControls(View label, TextView row, AppControl.InfoRow state) {
        int visibility = state == AppControl.InfoRow.HIDDEN ? View.GONE : View.VISIBLE;
        if (label.getVisibility() != visibility) label.setVisibility(visibility);
        if (row.getVisibility() != visibility) row.setVisibility(visibility);
        if (state == AppControl.InfoRow.HIDDEN) return;
        setIfChanged(row, getString(state == AppControl.InfoRow.READY
                ? R.string.info_pairing_controls_ready
                : state == AppControl.InfoRow.NOT_SET_UP
                ? R.string.info_pairing_controls_not_set_up
                : R.string.info_pairing_controls_checking));
        applyTone(row);
    }

    private static boolean pcPairedIn(JSONObject snapshot) {
        JSONObject gpu = snapshot == null ? null : snapshot.optJSONObject("gpu");
        JSONObject link = gpu == null ? null : gpu.optJSONObject("link");
        return link != null && link.optJSONObject("pc") != null;
    }

    private static String controlChallenge(JSONObject snapshot) {
        JSONObject control = controlOf(snapshot);
        return control == null || control.isNull("challenge")
                ? "" : control.optString("challenge", "");
    }

    private static JSONObject action(String name) {
        JSONObject body = new JSONObject();
        try {
            body.put("action", name);
        } catch (JSONException impossible) {
            throw new AssertionError(impossible);
        }
        return body;
    }

    /** One cancel request naming every open answer, so flags are set before the decode gate is released. */
    private static JSONObject cancelBody(List<String> ids) {
        JSONObject body = action("cancel");
        try {
            JSONArray array = new JSONArray();
            for (String id : ids) array.put(id);
            body.put("ids", array);
        } catch (JSONException impossible) {
            throw new AssertionError(impossible);
        }
        return body;
    }

    private static JSONObject cancelOneBody(String id) {
        JSONObject body = action("cancel");
        try {
            body.put("id", id);
        } catch (JSONException impossible) {
            throw new AssertionError(impossible);
        }
        return body;
    }

    private boolean sendAction(JSONObject body, String sentQuestion, long startedAtMs,
                            boolean retrying) {
        return sendAction(body, sentQuestion, startedAtMs, retrying, null);
    }

    private boolean sendAction(JSONObject body, String sentQuestion, long startedAtMs,
                               boolean retrying, JSONObject retryChecked) {
        return sendAction(body, sentQuestion, startedAtMs, retrying, retryChecked, null, null);
    }

    private boolean sendAction(JSONObject body, String sentQuestion, long startedAtMs,
                               boolean retrying, JSONObject retryChecked, FollowUpSubmission followUp, String notebookId) {
        if (!visible || !reachable || isBusy() || quitting) return false;
        stopWaitingForId = false;
        String draftAtSubmission = sentQuestion != null && !retrying
                ? prompt.getText().toString() : null;
        long submittedRevision = draftRevision;
        long submittedAtWallMs = System.currentTimeMillis();
        String actionName = body.optString("action");
        boolean allowing = "allow".equals(actionName);
        boolean pairingDecision = allowing || "deny".equals(actionName);
        JSONObject beforeAtTap = snapshot;
        boolean needsReconcile = sentQuestion != null && askRecovery.unresolved();
        if (retrying && !needsReconcile && retryChecked == null) {
            Map<String, String> retryIds = new HashMap<>();
            Map<String, String> retryStates = new HashMap<>();
            JSONArray panes = body.optJSONArray("panes");
            for (int index = 0; snapshot != null && panes != null && index < panes.length(); index++) {
                String pane = panes.optString(index);
                JSONObject answer = answerOf(snapshot, pane);
                retryIds.put(pane, answer == null ? "" : answer.optString("id"));
                retryStates.put(pane, answer == null ? "" : answer.optString("state"));
            }
            checkRetrySnapshot(body, sentQuestion, startedAtMs, retryIds, retryStates, false, notebookId);
            return true;
        }
        final PendingAsk submitted = sentQuestion != null && !needsReconcile
                ? new PendingAsk(retryChecked == null ? beforeAtTap : retryChecked,
                        body.optJSONArray("panes"), sentQuestion, startedAtMs,
                        submittedAtWallMs, retrying, draftAtSubmission, submittedRevision,
                        body.optString("request_id", ""), body.optString("request_id_epoch", ""),
                        retrying ? "" : NotebookChatMembership.ownerAtSend(
                                notebookId != null, notebookId)) : null;
        long attemptOwner = 0;
        if (sentQuestion != null && !needsReconcile) {
            SharedPreferences preferences = getPreferences(MODE_PRIVATE);
            String notebookAtSubmission = activeNotebookId;
            FollowUpSubmission metadata = retrying && latestFollowUp != null
                    && latestFollowUp.matches(sentQuestion) ? latestFollowUp : followUp;
            SendState.Marker marker = new SendState.Marker() {
                @Override public boolean unresolved() {
                    return preferences.getBoolean(PREF_UNRESOLVED_ASK, false);
                }
                @Override public boolean commitUnresolved() {
                    try {
                        String baseline = new AskRecoveryRecord(submitted.attempt,
                                submitted.startedAtMs, submitted.submittedAtWallMs,
                                bootCount(), submitted.retrying, packageUpdatedAtMs()).encode();
                        SharedPreferences.Editor editor = preferences.edit()
                                .putString(PREF_ASK_BASELINE, baseline);
                        writeFollowUp(editor, "submitted_follow_up", submitted.attempt.requestId, metadata);
                        return editor.putLong(PREF_UNRESOLVED_ASK_AT, System.currentTimeMillis())
                                .putString("submitted_notebook_id", notebookAtSubmission)
                                .putLong("submitted_notebook_at", submittedAtWallMs)
                                .putBoolean(PREF_UNRESOLVED_ASK, true).commit();
                    } catch (IOException invalid) {
                        return false;
                    }
                }
                @Override public void clearUnresolved() {
                    preferences.edit().putBoolean(PREF_UNRESOLVED_ASK, false)
                            .remove(PREF_ASK_BASELINE).remove(PREF_UNRESOLVED_ASK_AT).apply();
                }
            };
            SendState.Decision admission = sendState.admit(marker, prompt.getText().toString());
            if (admission != SendState.Decision.ADMITTED) {
                if (admission == SendState.Decision.ALREADY_UNRESOLVED) {
                    askRecovery.restoreUnknownUncertain();
                    error.setText(R.string.answer_ack_uncertain);
                } else {
                    error.setText(R.string.compose_not_sent);
                }
                updateButtons();
                return false;
            }
            attemptOwner = ASK_MARKER_OWNER.admitted();
        }
        if (sentQuestion != null) {
            clearedDraftRevision = -1;
            clearedDraft = "";
        }
        acting = sentQuestion == null || needsReconcile;
        handler.removeCallbacks(poll);
        setIfChanged(error, "");
        if (sentQuestion != null) setMainStatus(getString(needsReconcile
                ? R.string.answer_ack_uncertain : R.string.thinking));
        updateButtons();
        long cableGeneration = CABLE_SNAPSHOTS.generation();
        if (sentQuestion != null && !needsReconcile) {
            if (!retrying && !computerLinkLive(beforeAtTap)) archiveQuestion(true);
            long markerOwner = attemptOwner;
            draftSendToken = SEND_LANE.submit(() -> SendOutcome.post(body, submitted, markerOwner, cableGeneration));
            retainedUncertainAsk = submitted;
            retainedUncertainToken = draftSendToken;
            retainedUncertainOwner = markerOwner;
            updateButtons();
            return true;
        }
        network.execute(() -> {
            if (needsReconcile) {
                try {
                    JSONObject checked = client.getSnapshot();
                    handler.post(() -> {
                        acting = false;
                        if (!visible || quitting) return;
                        if (CABLE_SNAPSHOTS.accepts(cableGeneration)) {
                            reachable = true;
                            showSnapshot(checked);
                        }
                        if (askRecovery.unresolved()) {
                            error.setText(R.string.answer_ack_uncertain);
                        }
                        schedule(0);
                    });
                } catch (IOException | JSONException failure) {
                    handler.post(() -> {
                        acting = false;
                        if (!visible || quitting) return;
                        reachable = false;
                        showOffline(failure);
                        schedule(2000);
                    });
                }
                return; // Both Send and Try again stop at this reconciliation boundary.
            }
            try {
                String name = body.optString("action");
                JSONObject updated = AppControl.controlled(name)
                        ? postControl(name, AppControl.argument(name, body.optString("code"), ""),
                                proof -> withProof(body, proof), beforeAtTap)
                        : client.post(body);
                handler.post(() -> {
                    acting = false;
                    if (!visible || quitting) return;
                    if (CABLE_SNAPSHOTS.accepts(cableGeneration)) {
                        reachable = true;
                        showSnapshot(updated);
                    }
                    schedule(0);
                });
            } catch (IOException | JSONException failure) {
                handler.post(() -> {
                    acting = false;
                    if (!visible || quitting) return;
                    if (pairingDecision) {
                        if (!(failure instanceof AiClient.ApiException)
                                && !(failure instanceof ControlKeyMissing)) {
                            pairingFailure.responseLost(allowing, body.optString("code"));
                        } else {
                            pairingFailure.clear();
                        }
                        boolean oldCode = failure instanceof AiClient.ApiException
                                && PairingPrompt.oldRequest(failure.getMessage());
                        if (oldCode) {
                            rejectedPairingCode = PairingPrompt.formatCode(body.optString("code"));
                            showPairingProblem(getString(R.string.pairing_code_mismatch),
                                    true, R.string.pairing_code_mismatch);
                        } else {
                            String message = failure instanceof ControlKeyMissing
                                    ? keyMissingMessage((ControlKeyMissing) failure)
                                    : failure instanceof AiClient.ApiException
                                    ? failure.getMessage() : null;
                            if (message == null || message.trim().isEmpty()) {
                                message = getString(R.string.pairing_confirm_failed);
                            }
                            showPairingProblem(message, true, 0);
                        }
                        if (oldCode && !allowing) {
                            allow.setEnabled(false);
                            deny.setEnabled(false);
                        }
                        schedule(0);
                        return;
                    }
                    int refusal = failure instanceof AiClient.ApiException
                            ? PairingPrompt.actionRefusalResource(body.optString("action"),
                                    ((AiClient.ApiException) failure).code) : 0;
                    if (refusal != 0) {
                        error.setText(refusal);
                    } else {
                        error.setText(failure instanceof ControlKeyMissing
                                ? keyMissingMessage((ControlKeyMissing) failure)
                                : failure instanceof AiClient.ApiException
                                ? failure.getMessage() : getString(R.string.action_failed));
                    }
                    renderStatus();
                    updateButtons();
                    schedule(2000);
                });
            }
        });
        return true;
    }

    private void checkRetrySnapshot(JSONObject body, String sentQuestion, long startedAtMs,
                                    Map<String, String> retryIds, Map<String, String> retryStates,
                                    boolean rechecked, String notebookId) {
        acting = true;
        handler.removeCallbacks(poll);
        updateButtons();
        long generation = CABLE_SNAPSHOTS.generation();
        network.execute(() -> {
            JSONObject result = null;
            Exception problem = null;
            try {
                result = client.getSnapshot();
            } catch (IOException | JSONException failure) {
                problem = failure;
            }
            JSONObject checked = result;
            Exception failure = problem;
            handler.post(() -> {
                acting = false;
                if (!visible || quitting) return;
                RetryControls.SnapshotDecision decision = RetryControls.snapshotDecision(
                        CABLE_SNAPSHOTS, generation, !rechecked && reachable, cableConnected,
                        computerHeartbeatLive(checked));
                if (decision == RetryControls.SnapshotDecision.RECHECK) {
                    checkRetrySnapshot(body, sentQuestion, startedAtMs, retryIds, retryStates, true, notebookId);
                    return;
                }
                if (decision == RetryControls.SnapshotDecision.STALE) {
                    if (reachable) {
                        setIfChanged(error, getString(R.string.action_failed));
                        applyErrorView();
                    }
                    updateButtons();
                    schedule(reachable ? 2000 : 0);
                    return;
                }
                if (failure != null) {
                    reachable = false;
                    showOffline(failure);
                    schedule(2000);
                    return;
                }
                JSONArray requested = body.optJSONArray("panes");
                if (decision == RetryControls.SnapshotDecision.PHONE_ONLY) {
                    for (int i = requested.length() - 1; i >= 0; i--) {
                        if (PaneKeys.pc(requested.optString(i))) requested.remove(i);
                    }
                }
                if (requested.length() == 0 || retryChanged(checked, requested,
                        sentQuestion, retryIds, retryStates)) {
                    reachable = true;
                    showSnapshot(checked);
                    schedule(0);
                } else if (!sendAction(body, sentQuestion, startedAtMs, true, checked, null, notebookId)) {
                    schedule(0);
                }
            });
        });
    }

    private void onSendOutcome(long token, SendOutcome outcome, Throwable unexpected) {
        if (!SEND_LANE.ready(token)) return;
        if (outcome == null) {
            if (retainedUncertainAsk != null && retainedUncertainToken == token
                    && ASK_MARKER_OWNER.owns(retainedUncertainOwner)) {
                pendingAsk = retainedUncertainAsk;
                pendingAskToken = token;
                askRecovery.markUncertain(pendingAsk.attempt);
            } else {
                restoreSavedAttempt(getPreferences(MODE_PRIVATE));
            }
            SEND_LANE.consume(token);
            if (!visible || quitting) return;
            if (askRecovery.unresolved()) error.setText(R.string.answer_ack_uncertain);
            updateButtons();
            schedule(0);
            return;
        }
        if (!ASK_MARKER_OWNER.owns(outcome.markerOwner)) {
            SEND_LANE.consume(token);
            schedule(0);
            return;
        }
        PendingAsk submitted = outcome.ask;
        boolean fresh = CABLE_SNAPSHOTS.accepts(outcome.cableGeneration);
        if (outcome.failure == null && (!usableAnswerSnapshot(outcome.updated)
                || !confirmsIdentity(outcome.updated, submitted))) {
            pendingAsk = submitted;
            pendingAskToken = token;
            retainedUncertainAsk = submitted;
            retainedUncertainToken = token;
            retainedUncertainOwner = outcome.markerOwner;
            askRecovery.markUncertain(submitted.attempt);
            SEND_LANE.consume(token);
            if (!visible || quitting) return;
            if (!fresh) {
                schedule(0);
                return;
            }
            if (outcome.updated != null && (outcome.updated.optBoolean("locked")
                    || usableAnswerSnapshot(outcome.updated))) {
                showSnapshot(outcome.updated);
            } else {
                showOffline(new IOException("missing panes"));
            }
            schedule(2000);
            return;
        }
        if (outcome.failure == null) {
            retainedUncertainAsk = null;
            retainedUncertainToken = retainedUncertainOwner = 0;
            pendingAsk = null;
            askRecovery.resolve();
            // Bind the new answer IDs even when folded or in the background, so the
            // answers this Send started are not shown as "Not asked this time" later.
            if (!outcome.updated.optBoolean("locked")) {
                String acceptedQuestion = acceptedQuestion(outcome.updated, submitted);
                lastSubmittedQuestion = acceptedQuestion;
                rememberStarts(outcome.updated, submitted, acceptedQuestion, null);
                clearDraftIfUntouched(token, submitted.draft, submitted.draftRevision);
            }
            if (draftSendToken == token) draftSendToken = 0;
            getPreferences(MODE_PRIVATE).edit().putBoolean(PREF_UNRESOLVED_ASK, false)
                    .remove(PREF_ASK_BASELINE).remove(PREF_UNRESOLVED_ASK_AT).apply();
            SEND_LANE.consume(token);
            if (!visible || quitting) return;
            if (fresh) {
                reachable = true;
                showSnapshot(outcome.updated);
            }
            schedule(0);
            return;
        }
        if (confirmedNotStarted(outcome.failure, submitted)) {
            retainedUncertainAsk = null;
            retainedUncertainToken = retainedUncertainOwner = 0;
            pendingAsk = null;
            pendingAskToken = 0;
            if (draftSendToken == token) draftSendToken = 0;
            askRecovery.resolve();
            getPreferences(MODE_PRIVATE).edit().putBoolean(PREF_UNRESOLVED_ASK, false)
                    .remove(PREF_ASK_BASELINE).remove(PREF_UNRESOLVED_ASK_AT).apply();
            SEND_LANE.consume(token);
            if (!visible || quitting) return;
            if (outcome.failure instanceof AiClient.NotDispatchedException) {
                if (outcome.refreshed != null && usableAnswerSnapshot(outcome.refreshed)) {
                    if (submitted.draftRevision == draftRevision) {
                        sendState.rememberNotSent(prompt.getText().toString());
                    }
                    if (fresh) {
                        reachable = true;
                        showSnapshot(outcome.refreshed);
                    }
                    schedule(0);
                } else if (fresh) {
                    reachable = false;
                    showOffline(outcome.failure);
                    schedule(2000);
                } else {
                    schedule(0);
                }
                return;
            }
            error.setText(outcome.failure.getMessage());
            renderStatus();
            updateButtons();
            schedule(2000);
            return;
        }
        pendingAsk = submitted;
        pendingAskToken = token;
        retainedUncertainAsk = submitted;
        retainedUncertainToken = token;
        retainedUncertainOwner = outcome.markerOwner;
        askRecovery.markUncertain(submitted.attempt);
        SEND_LANE.consume(token);
        if (!visible || quitting) return;
        if (fresh && outcome.refreshed != null) {
            reachable = true;
            showSnapshot(outcome.refreshed);
        } else if (fresh) {
            reachable = false;
            showOffline(outcome.failure);
        }
        schedule(0);
    }

    private static boolean retryChanged(JSONObject checked, JSONArray requested,
                                        String question, Map<String, String> beforeIds,
                                        Map<String, String> beforeStates) {
        if (checked.optBoolean("locked") || checked.optJSONObject("phone") == null
                || checked.optJSONObject("gpu") == null) return true;
        for (int index = 0; requested != null && index < requested.length(); index++) {
            String pane = requested.optString(index);
            JSONObject answer = answerOf(checked, pane);
            if (answer == null) continue;
            String id = answer.optString("id");
            if (!id.isEmpty() && !id.equals(beforeIds.get(pane))) return true;
            if (open(answer) && !id.isEmpty()) return true;
            if (!question.equals(answer.optString("question"))) continue;
            if ("failed".equals(beforeStates.get(pane))
                    && !"failed".equals(answer.optString("state"))) return true;
        }
        return false;
    }

    private void renderComposerNotice() {
        boolean show = visible && !quitting && !composeFocus.visible()
                && !pairingShowing() && notesPageRoot == null
                && draftSendNotice() == R.string.compose_send_unconfirmed;
        if (show && composerNotice.getVisibility() != View.VISIBLE) {
            composerNotice.setAccessibilityLiveRegion(sendState.takeUnconfirmedAnnouncement()
                    ? View.ACCESSIBILITY_LIVE_REGION_POLITE : View.ACCESSIBILITY_LIVE_REGION_NONE);
            composerNotice.setVisibility(View.VISIBLE);
            composerNotice.setText(R.string.compose_send_unconfirmed);
        } else if (!show && composerNotice.getVisibility() != View.GONE) {
            composerNotice.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_NONE);
            composerNotice.setVisibility(View.GONE);
            composerNotice.setText("");
        }
    }

    private int draftSendNotice() {
        SendState.Notice notice = sendState.notice();
        if (notice == null || askRecovery.unresolved()) return 0;
        return notice == SendState.Notice.NOT_SENT
                ? R.string.compose_not_sent : R.string.compose_send_unconfirmed;
    }

    private void clearDraftIfUntouched(long token, String draft, long submittedRevision) {
        if (!SendState.mayClearDraft(draftSendToken, token, draftRevision, submittedRevision,
                draft, prompt.getText().toString())) {
            return;
        }
        prompt.setText(""); // an open editor mirrors the card field, so it clears too
        clearedDraft = draft;
        clearedDraftRevision = draftRevision;
        // The reader is typing the next question in the editor: leave its keyboard up.
        if (!composeFocus.editing()) hideKeyboard();
    }

    private void rememberStarts(JSONObject updated, PendingAsk submitted, String sentQuestion,
                                Set<String> bindablePanes) {
        JSONArray requested = submitted.requested;
        String notebookId = submitted.notebookId;
        if (requested == null) return;
        recordTurnCompletions(submitted.before);
        long startedAtMs = submitted.startedAtMs;
        long submittedAtWallMs = submitted.submittedAtWallMs;
        boolean retrying = submitted.retrying;
        String requestId = submitted.attempt.requestId;
        questionStartedAtMs = startedAtMs;
        overallElapsedMs = -1;
        if (!retrying) {
            revealCoverRun = true;
            revealSubmittedQuestion = visible && !quitting;
            laneHealth.reset();
            retriedPreviousIds.clear();
            laneRetryRebind.clear();
            laneRetryStarts.clear();
            latestRequestIds.clear();
            latestRequestedPanes.clear();
            previousAnswerIds.clear();
            displayedPanes.clear();
            for (int index = 0; index < requested.length(); index++) {
                String pane = requested.optString(index);
                if (PaneKeys.valid(pane) && !displayedPanes.contains(pane)) displayedPanes.add(pane);
            }
            displayPinned = true;
            archivedIssueId = "";
            askNotebookId = notebookId;
        }
        SharedPreferences preferences = getPreferences(MODE_PRIVATE);
        boolean ownSubmission = preferences.getLong("submitted_notebook_at", 0) == submittedAtWallMs;
        if (!retrying) {
            latestNotebookId = ownSubmission
                    ? preferences.getString("submitted_notebook_id", NotebookMigration.DEFAULT_NOTEBOOK_ID)
                    : NotebookMigration.DEFAULT_NOTEBOOK_ID;
        }
        latestFollowUpId = requestId;
        FollowUpSubmission followUp = !requestId.isEmpty() || ownSubmission
                ? readFollowUp(preferences, "submitted_follow_up", requestId) : null;
        latestFollowUp = followUp == null ? null : followUp.withAcceptedWire(sentQuestion);
        latestRequestAtWallMs = submittedAtWallMs;
        latestRequestAtElapsedMs = SystemClock.elapsedRealtime();
        List<String> acceptedPanes = new ArrayList<>();
        Map<String, String> bound = new HashMap<>();
        for (int index = 0; index < requested.length(); index++) {
            String pane = requested.optString(index);
            if (!PaneKeys.valid(pane)) continue;
            acceptedPanes.add(pane);
            latestRequestedPanes.add(pane);
            latestRequestIds.remove(pane);
            JSONObject previousAnswer = answerOf(submitted.before, pane);
            String previousId = previousAnswer == null ? "" : previousAnswer.optString("id");
            previousAnswerIds.put(pane, previousId);
            if (retrying) retriedPreviousIds.put(pane, previousId);
            JSONObject answer = answerOf(updated, pane);
            if (answer == null || !sentQuestion.equals(answer.optString("question"))) continue;
            String id = answer.optString("id");
            if (!id.isEmpty() && !id.equals(previousId)
                    && (bindablePanes == null || bindablePanes.contains(pane))) {
                latestRequestIds.put(pane, id);
                bound.put(pane, id);
                if (startedAtMs > 0) answerStarts.put(id, startedAtMs);
            }
        }
        String typed = followUp == null ? submitted.question : followUp.typed();
        String turnNotebookId = notebookStore.hasNotebookId(latestNotebookId) ? latestNotebookId : "";
        String parentId = latestParentId();
        writeTurnMemory(memory -> memory.accepted(submittedAtWallMs, requestId, typed,
                turnNotebookId, parentId, acceptedPanes, sentQuestion, bound));
        recordTurnCompletions(updated);
        saveLatestRequest();
    }

    private void hideKeyboard() {
        InputMethodManager keyboard =
                (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (keyboard != null) keyboard.hideSoftInputFromWindow(prompt.getWindowToken(), 0);
        prompt.clearFocus();
    }

    // ---- Focused editor -------------------------------------------------------------------

    /** The card field opens the focused editor instead of taking the keyboard itself. */
    private void makePromptOpenFocus() {
        // Touch never focuses the card field (a tap opens the editor); a hardware keyboard
        // can still move focus to it and type, as before.
        prompt.setFocusableInTouchMode(false);
        prompt.setLongClickable(false);
        prompt.setOnClickListener(view -> openComposeFocus(true));
        // Typed into directly (hardware keyboard): the dock steps aside.
        prompt.setOnFocusChangeListener((view, focused) -> applyDockVisibility());
        prompt.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host,
                    AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.addAction(new AccessibilityNodeInfo.AccessibilityAction(
                        AccessibilityNodeInfo.ACTION_CLICK, getString(R.string.compose_open_action)));
            }
        });
    }

    private void ensureFocusViews() {
        if (focusLayer != null) return;
        FrameLayout root = findViewById(R.id.root);
        focusLayer = new FrameLayout(this);
        focusLayer.setVisibility(View.GONE);
        // Above every root sibling, including the bottom dock that setupNotesDock()
        // brings to front later: Z orders drawing and touches, child order alone does not.
        // No outline, so the Z casts no shadow (the lift is outline and scrim only).
        focusLayer.setOutlineProvider(null);
        focusLayer.setTranslationZ(dp(ComposeFocusLayout.LAYER_Z_DP));
        focusScrim = new View(this);
        focusScrim.setBackgroundColor(Color.BLACK);
        focusScrim.setAlpha(0f);
        focusScrim.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        focusScrim.setOnClickListener(view -> closeComposeFocus(false));
        focusLayer.addView(focusScrim, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        focusCard = new LinearLayout(this);
        focusCard.setOrientation(LinearLayout.VERTICAL);
        focusCard.setClickable(true); // taps on the card never reach the scrim
        focusCard.setAccessibilityPaneTitle(getString(R.string.compose_focus_title));
        focusLabel = new TextView(this);
        focusLabel.setText(R.string.compose_focus_title);
        focusLabel.setAccessibilityHeading(true);
        focusLabel.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        focusCard.addView(focusLabel, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        focusEditor = new SendEditText(this, null);
        focusEditor.setId(View.generateViewId());
        focusEditor.setSaveEnabled(false);
        focusEditor.setInputType(EditorInfo.TYPE_CLASS_TEXT
                | EditorInfo.TYPE_TEXT_FLAG_CAP_SENTENCES | EditorInfo.TYPE_TEXT_FLAG_MULTI_LINE);
        focusEditor.setImeOptions(EditorInfo.IME_ACTION_SEND | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        focusEditor.setGravity(Gravity.TOP | Gravity.START);
        focusEditor.setHint(R.string.question_hint);
        focusEditor.setVerticalScrollBarEnabled(true);
        focusEditor.setOnEditorActionListener((view, actionId, event) -> {
            boolean sendAction = actionId == EditorInfo.IME_ACTION_SEND;
            boolean enter = event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                    && !event.isShiftPressed();
            if (!sendAction && !enter) return false;
            // The keyboard key only sends; it never stops running answers (that is the Stop button).
            if (event == null || event.getAction() == KeyEvent.ACTION_DOWN) focusSendQuestion();
            return true;
        });
        focusEditor.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable text) {
                // Every edit lands in the card field at once, so the draft revision sees it
                // and an acknowledged Send never clears words typed after it.
                if (ComposerDraftSync.shouldCopyEditorToPrompt(composeFocus.editing(),
                        text.toString(), prompt.getText().toString())) copyFocusTextToPrompt();
                if (focusErrorWanted) {
                    focusErrorWanted = false;
                    focusError.setVisibility(View.GONE);
                    layoutFocusCard();
                }
            }
        });
        focusFollowUpSource = outlineButton(getString(R.string.follow_up_chain));
        focusFollowUpSource.setVisibility(View.GONE);
        focusFollowUpSource.setSingleLine(true);
        focusFollowUpSource.setEllipsize(TextUtils.TruncateAt.END);
        focusFollowUpSource.setOnClickListener(view -> chooseFollowUpSource());
        focusCard.addView(focusFollowUpSource, touchParams());

        focusLabel.setLabelFor(focusEditor.getId());
        LinearLayout.LayoutParams editorParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        editorParams.topMargin = dp(ComposeFocusLayout.EDITOR_GAP_DP);
        focusCard.addView(focusEditor, editorParams);

        focusError = new TextView(this);
        focusError.setVisibility(View.GONE);
        focusError.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        // A long error is cut to a few lines (TalkBack reads it whole) so Close / Send stay up.
        focusError.setEllipsize(TextUtils.TruncateAt.END);
        focusError.setMaxLines(ComposeFocusLayout.errorMaxLines(coverMode));
        LinearLayout.LayoutParams errorParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        errorParams.topMargin = dp(Space.S);
        focusCard.addView(focusError, errorParams);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        focusClose = outlineButton(getString(R.string.close));
        focusClose.setContentDescription(getString(R.string.compose_close_description));
        focusClose.setOnClickListener(view -> closeComposeFocus(false));
        row.addView(focusClose, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.MATCH_PARENT));
        focusSend = new Button(this);
        focusSend.setAllCaps(false);
        focusSend.setOnClickListener(view -> focusPrimaryAction());
        LinearLayout.LayoutParams sendParams = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.MATCH_PARENT, 1f);
        sendParams.leftMargin = dp(Space.S);
        row.addView(focusSend, sendParams);
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(ComposeFocusLayout.actionRowDp(coverMode)));
        rowParams.topMargin = dp(ComposeFocusLayout.actionGapDp(coverMode));
        focusCard.addView(row, rowParams);
        focusRow = row;

        FrameLayout.LayoutParams cardParams = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM);
        focusLayer.addView(focusCard, cardParams);
        root.addView(focusLayer, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        if (Build.VERSION.SDK_INT >= 30) {
            focusLayer.setOnApplyWindowInsetsListener((view, insets) -> {
                Insets bars = insets.getInsets(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                Insets keyboard = insets.getInsets(WindowInsets.Type.ime());
                boolean imeVisible = insets.isVisible(WindowInsets.Type.ime());
                focusInsetTop = bars.top;
                focusInsetLeft = bars.left;
                focusInsetRight = bars.right;
                focusInsetBottom = ComposeFocusLayout.bottomInsetPx(keyboard.bottom, bars.bottom);
                layoutFocusCard();
                boolean hidden = focusImeVisible && !imeVisible;
                focusImeVisible = imeVisible;
                composeFocus.imeVisibility(imeVisible);
                if (hidden && composeFocus.closesOnImeHidden(focusEditor.length() == 0)) {
                    closeComposeFocus(false);
                }
                return insets;
            });
        } else {
            // Android 10: the insets carry no IME visibility. Each layout posts one reading,
            // taken once the pass is over; a dismissal counts only from a settled one.
            focusLayer.getViewTreeObserver().addOnGlobalLayoutListener(this::onFocusLayoutApi29);
        }
        focusLayer.addOnLayoutChangeListener((view, left, top, right, bottom,
                oldLeft, oldTop, oldRight, oldBottom) -> {
            if (bottom - top != oldBottom - oldTop || right - left != oldRight - oldLeft) {
                view.post(this::layoutFocusCard);
            }
        });
    }

    /**
     * Android 10 only, on every global layout. Nothing is recorded here: a reading taken
     * mid-pass (a fold or resize still settling) can say "hidden" for a keyboard that is up.
     * One reading is posted for after the pass instead.
     */
    private void onFocusLayoutApi29() {
        if (focusLayer == null) return;
        scheduleFocusImeRead();
    }

    /** Android 10 only: at most one pending reading, run after the current layout pass. */
    private void scheduleFocusImeRead() {
        if (focusLayer == null || !focusImeSettle.schedule()) return;
        focusLayer.post(this::readFocusImeSettled);
    }

    /**
     * Android 10 only: the reading posted by scheduleFocusImeRead. Up is recorded at once; a
     * dismissal only when settled (Api29ImeSettle); a hidden reading after a resize keeps "up"
     * and posts one more reading.
     */
    private void readFocusImeSettled() {
        if (focusLayer == null || !composeFocus.editing()) {
            focusImeSettle.dropped();
            return;
        }
        switch (focusImeSettle.settled(focusImeVisible, readFocusImeApi29())) {
            case UP:
                focusImeVisible = true;
                composeFocus.imeVisibility(true);
                break;
            case HIDDEN:
                focusImeVisible = false;
                break;
            case RECHECK:
                scheduleFocusImeRead();
                break;
        }
    }

    /**
     * Android 10 only: the keyboard's visibility from the root insets and the visible display
     * frame. With no laid-out root there is no reading, and the last one stands.
     */
    @SuppressWarnings("deprecation") // system and stable insets: only read below API 30
    private boolean readFocusImeApi29() {
        View root = focusLayer.getRootView();
        if (root == null || root.getHeight() <= 0) return focusImeVisible;
        root.getWindowVisibleDisplayFrame(focusVisibleFrame);
        root.getLocationOnScreen(focusRootOnScreen);
        WindowInsets rootInsets = root.getRootWindowInsets();
        int systemBottom = rootInsets == null ? 0 : rootInsets.getSystemWindowInsetBottom();
        int stableBottom = rootInsets == null ? 0 : rootInsets.getStableInsetBottom();
        return ComposeFocusState.imeVisibleOnApi29(systemBottom, stableBottom,
                focusRootOnScreen[1] + root.getHeight(), focusVisibleFrame.bottom,
                dp(ComposeFocusState.IME_MIN_DP));
    }

    /** Black and white only: paper card, ink outline (the lift is outline and scrim, never a shadow). */
    private void styleFocusViews() {
        boolean cover = coverMode;
        GradientDrawable card = new GradientDrawable();
        card.setColor(parseHex(palette.paper()));
        card.setStroke(Math.max(1, dp(ComposeFocusLayout.OUTLINE_DP)), parseHex(palette.ink()));
        focusCard.setBackground(card);
        typography.kicker(focusLabel);
        focusLabel.setTextColor(themeColor(R.color.newspaper_ink));
        typography.body(focusEditor, typography.bodySp());
        focusEditor.setBackground(panelDrawable(palette.stroke()));
        focusEditor.setTextColor(themeColor(R.color.newspaper_ink));
        focusEditor.setHintTextColor(themeColor(R.color.you_asked_label));
        focusEditor.setMinLines(ComposeFocusLayout.minLines(cover));
        focusEditor.setMaxLines(ComposeFocusLayout.maxLines(cover));
        typography.body(focusError, typography.bodySp());
        focusError.setTextColor(parseHex(palette.error()));
        typography.body(focusSend, typography.bodySp());
        styleChromeOutline(focusClose);
        focusStopMode = null;
        syncFocusButtons();
        int actionHeight = dp(ComposeFocusLayout.actionRowDp(cover));
        int actionLayoutHeight = typography.readerEnabled()
                ? LinearLayout.LayoutParams.WRAP_CONTENT : actionHeight;
        focusRow.setMinimumHeight(actionHeight);
        LinearLayout.LayoutParams actionParams = (LinearLayout.LayoutParams) focusRow.getLayoutParams();
        if (actionParams.height != actionLayoutHeight) {
            actionParams.height = actionLayoutHeight;
            focusRow.setLayoutParams(actionParams);
        }
        if (typography.readerEnabled()) readerTextStyle.apply(focusCard);
    }

    /** Above the keyboard (or the navigation bar), inside the cutouts, never under either. */
    private void layoutFocusCard() {
        if (focusLayer == null || focusCard == null) return;
        float density = getResources().getDisplayMetrics().density;
        int widthPx = focusLayer.getWidth() > 0 ? focusLayer.getWidth()
                : Math.round(contentWidthDp * density);
        int heightPx = focusLayer.getHeight() > 0 ? focusLayer.getHeight()
                : Math.round(getResources().getConfiguration().screenHeightDp * density);
        int side = dp(ComposeFocusLayout.sideMarginDp(Math.round(widthPx / density),
                coverMode, compactLayout));
        int gap = dp(ComposeFocusLayout.gapDp(coverMode));
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) focusCard.getLayoutParams();
        int left = focusInsetLeft + side, right = focusInsetRight + side;
        int bottom = focusInsetBottom + gap;
        int cardWidth = widthPx - left - right;
        int space = heightPx - focusInsetTop - bottom;
        if (focusErrorWanted) {
            // The error line gives way before the Close / Send row: only the lines that fit
            // beside the tight card and one line of text, never more than its maximum, and
            // none at all when not one fits (the row has priority; a Toast says the text).
            // Its heights are measured once, at one width for both cards, and the budget
            // here and focusChromePx's fit below read the same figures, so the error never
            // takes the text area's last line. The view's line cap is then set once.
            int maxLines = ComposeFocusLayout.errorMaxLines(coverMode);
            int[] errorPx = focusErrorHeights(focusErrorWidthPx(cardWidth), maxLines);
            focusErrorHeightsPx = errorPx;
            int lines = ComposeFocusLayout.errorLines(space, focusChromePx(cardWidth, true, false),
                    ((LinearLayout.LayoutParams) focusError.getLayoutParams()).topMargin,
                    ComposeFocusLayout.linesHeightPx(1, focusEditor.getLineHeight(),
                            2 * dp(ComposeFocusLayout.TIGHT_DP)),
                    maxLines, candidate -> errorPx[candidate]);
            focusErrorLines = lines;
            int shown = lines > 0 ? View.VISIBLE : View.GONE;
            if (focusError.getVisibility() != shown) focusError.setVisibility(shown);
            int keep = lines > 0 ? lines : maxLines;
            if (focusError.getMaxLines() != keep) focusError.setMaxLines(keep);
        }
        // The text area shrinks (and scrolls inside itself) so Close and Send always fit; on a
        // very short window the heading and paddings give way first so one line stays.
        ComposeFocusLayout.Fit fit = ComposeFocusLayout.fit(space, gap,
                focusChromePx(cardWidth, false, true), focusChromePx(cardWidth, true, true),
                focusEditor.getLineHeight(), 2 * dp(ComposeFocusLayout.EDITOR_PADDING_DP),
                2 * dp(ComposeFocusLayout.TIGHT_DP), ComposeFocusLayout.minLines(coverMode),
                ComposeFocusLayout.maxLines(coverMode));
        applyFocusFit(fit.tight);
        int top = focusInsetTop + fit.topGapPx;
        int editorMax = fit.editorMaxPx, editorMin = fit.editorMinPx;
        if (focusEditor.getMaxHeight() != editorMax) focusEditor.setMaxHeight(editorMax);
        if (focusEditor.getMinHeight() != editorMin) focusEditor.setMinHeight(editorMin);
        if (params.leftMargin != left || params.rightMargin != right
                || params.topMargin != top || params.bottomMargin != bottom) {
            params.setMargins(left, top, right, bottom);
            focusCard.setLayoutParams(params);
        }
    }

    /**
     * Everything on the card except the text area, measured at the card's width so a larger
     * system font and the inline error line are counted. {@code tight}: without the heading
     * and with the small paddings {@link #applyFocusFit} uses on a very short window.
     * {@code withError}: count the inline error line when it shows.
     */
    private int focusChromePx(int cardWidthPx, boolean tight, boolean withError) {
        int pad = dp(tight ? ComposeFocusLayout.TIGHT_DP : ComposeFocusLayout.paddingDp(coverMode));
        int inner = focusInnerPx(cardWidthPx, tight);
        int chrome = 2 * pad;
        if (!tight && !sourceReplacesFocusLabel()) chrome += measuredHeight(focusLabel, inner);
        if (focusFollowUpSource.getVisibility() != View.GONE) {
            chrome += measuredHeight(focusFollowUpSource, inner)
                    + ((LinearLayout.LayoutParams) focusFollowUpSource.getLayoutParams()).topMargin;
        }
        chrome += dp(tight ? ComposeFocusLayout.TIGHT_DP : ComposeFocusLayout.EDITOR_GAP_DP);
        if (withError && focusError.getVisibility() != View.GONE) {
            chrome += ((LinearLayout.LayoutParams) focusError.getLayoutParams()).topMargin
                    + focusErrorPx(focusErrorLines);
        }
        chrome += dp(tight ? ComposeFocusLayout.TIGHT_DP : ComposeFocusLayout.actionGapDp(coverMode));
        chrome += typography.readerEnabled() ? measuredHeight(focusRow, inner)
                : dp(ComposeFocusLayout.actionRowDp(coverMode));
        return chrome;
    }

    /** The card's width inside its padding (usual, or tight on a very short window). */
    private int focusInnerPx(int cardWidthPx, boolean tight) {
        int pad = dp(tight ? ComposeFocusLayout.TIGHT_DP : ComposeFocusLayout.paddingDp(coverMode));
        return Math.max(0, cardWidthPx - 2 * pad);
    }

    /**
     * The one width the error line is measured at, for the usual and the tight card alike: the
     * usual card's inner width, the narrower of the two, so neither card under-counts it.
     */
    private int focusErrorWidthPx(int cardWidthPx) {
        return Math.min(focusInnerPx(cardWidthPx, false), focusInnerPx(cardWidthPx, true));
    }

    /**
     * The inline error line's height cut to 0..maxLines lines at {@code widthPx}, from one
     * layout of its text with the view's own paint, spacing and padding. The view itself is
     * not changed, so a layout callback never rewrites its line cap while measuring.
     */
    private int[] focusErrorHeights(int widthPx, int maxLines) {
        int[] heights = new int[maxLines + 1];
        CharSequence text = focusError.getText();
        int pad = focusError.getCompoundPaddingTop() + focusError.getCompoundPaddingBottom();
        int textWidth = Math.max(1, widthPx - focusError.getCompoundPaddingLeft()
                - focusError.getCompoundPaddingRight());
        StaticLayout layout = StaticLayout.Builder
                .obtain(text, 0, text.length(), focusError.getPaint(), textWidth)
                .setLineSpacing(focusError.getLineSpacingExtra(),
                        focusError.getLineSpacingMultiplier())
                .setIncludePad(focusError.getIncludeFontPadding())
                .setUseLineSpacingFromFallbacks(focusError.isFallbackLineSpacing())
                .setBreakStrategy(focusError.getBreakStrategy())
                .setHyphenationFrequency(focusError.getHyphenationFrequency())
                .build();
        int count = layout.getLineCount();
        for (int lines = 1; lines <= maxLines; lines++) {
            int cut = Math.min(lines, count);
            heights[lines] = pad + (cut > 0 ? layout.getLineBottom(cut - 1) : 0)
                    + (cut < count ? layout.getBottomPadding() : 0);
        }
        return heights;
    }

    /** The error line's height at {@code lines}, from the last layout's one measurement. */
    private int focusErrorPx(int lines) {
        int[] heights = focusErrorHeightsPx;
        if (lines <= 0 || heights == null) return 0;
        return heights[Math.min(lines, heights.length - 1)];
    }

    private static int measuredHeight(View view, int widthPx) {
        view.measure(View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        return view.getMeasuredHeight();
    }

    /**
     * Usual card, or the tight one for a very short window: heading hidden (its words stay
     * on the card for TalkBack) and paddings small. The Close / Send row always shows.
     */
    private void applyFocusFit(boolean tight) {
        int pad = dp(tight ? ComposeFocusLayout.TIGHT_DP : ComposeFocusLayout.paddingDp(coverMode));
        focusCard.setPadding(pad, pad, pad, pad);
        int editorPad = dp(tight ? ComposeFocusLayout.TIGHT_DP : ComposeFocusLayout.EDITOR_PADDING_DP);
        focusEditor.setPadding(editorPad, editorPad, editorPad, editorPad);
        focusLabel.setVisibility(tight || sourceReplacesFocusLabel() ? View.GONE : View.VISIBLE);
        focusCard.setContentDescription(tight ? getString(R.string.compose_focus_title) : null);
        setTopMargin(focusEditor,
                dp(tight ? ComposeFocusLayout.TIGHT_DP : ComposeFocusLayout.EDITOR_GAP_DP));
        setTopMargin(focusRow,
                dp(tight ? ComposeFocusLayout.TIGHT_DP : ComposeFocusLayout.actionGapDp(coverMode)));
    }

    private boolean sourceReplacesFocusLabel() {
        return coverMode && focusFollowUpSource.getVisibility() == View.VISIBLE;
    }

    /** The editor's main button mirrors the card's Send / Stop toggle and its enabled state. */
    private void syncFocusButtons() {
        if (focusSend == null || !composeFocus.visible()) return;
        boolean stopMode = stop.getVisibility() == View.VISIBLE;
        if (focusStopMode == null || focusStopMode != stopMode) {
            focusStopMode = stopMode;
            focusSend.setText(stopMode ? R.string.stop : R.string.send);
            FocusActionStyle.apply(DesignTokens.active != null, stopMode, focusSend,
                    new FocusActionStyle.Styles() {
                        @Override public void primary(Button button) { stylePrimaryButton(button); }
                        @Override public void outline(Button button) { styleChromeOutline(button); }
                        @Override public void composer(Button button, boolean primary) {
                            styleComposerAction(button, primary);
                        }
                    });
        }
        focusSend.setEnabled(stopMode ? stop.isEnabled() : send.isEnabled());
    }

    /** The on-screen Send / Stop button: Stop while answers run, otherwise the send path. */
    private void focusPrimaryAction() {
        if (!composeFocus.editing()) return;
        if (stop.getVisibility() == View.VISIBLE) {
            if (stop.isEnabled()) stopAnswers();
            return;
        }
        focusSendQuestion();
    }

    /** Send from the editor (button or keyboard). A refused send keeps the editor and words. */
    private void focusSendQuestion() {
        if (!composeFocus.editing()) return;
        copyFocusTextToPrompt();
        if (!askModels()) {
            showComposeSendRefusal();
        } else if (FOLLOW_UP_PREPARATION.pending() == null) {
            closeComposeFocus(true);
        }
    }

    private void showComposeSendRefusal() {
        CharSequence why = stop.getVisibility() == View.VISIBLE ? null : error.getText();
        showFocusSendError(TextUtils.isEmpty(why) ? getString(R.string.compose_not_sent) : why);
    }

    private void setFocusSendError(CharSequence message, boolean announce) {
        focusError.setAccessibilityLiveRegion(announce
                ? View.ACCESSIBILITY_LIVE_REGION_POLITE : View.ACCESSIBILITY_LIVE_REGION_NONE);
        focusErrorWanted = true;
        focusError.setVisibility(View.VISIBLE);
        if (!TextUtils.equals(focusError.getText(), message)) focusError.setText(message);
        layoutFocusCard();
    }

    private void showFocusSendError(CharSequence message) {
        setFocusSendError(message, true);
        if (ComposeFocusLayout.errorNotice(focusErrorLines) == ComposeFocusLayout.ErrorNotice.TOAST) {
            showTextNotice(getWindow(), message, Toast.LENGTH_LONG, true);
        }
    }

    /** The card field changed under an open editor: show the same words there. */
    private void syncPromptToFocusEditor() {
        if (focusEditor == null || !composeFocus.editing()) return;
        String text = prompt.getText().toString();
        Editable editorText = focusEditor.getText();
        boolean composing = BaseInputConnection.getComposingSpanStart(editorText) >= 0
                || BaseInputConnection.getComposingSpanEnd(editorText) >= 0;
        if (!ComposerDraftSync.shouldCopyPromptToEditor(true, composing, text,
                editorText.toString())) return;
        focusEditor.setText(text);
        focusEditor.setSelection(focusEditor.length());
    }

    /** Only a real change touches the card field, so an untouched draft can still be cleared. */
    private void copyFocusTextToPrompt() {
        String text = focusEditor.getText().toString();
        if (!text.equals(prompt.getText().toString())) {
            prompt.setText(text);
            prompt.setSelection(prompt.length());
        }
    }

    private void openComposeFocus(boolean animate) {
        // Never over a pairing request's Allow / Not now (a tap, or a restore after a rebuild).
        if (!ComposeFocusState.mayOpen(pairingShowing())) return;
        boolean opened = animate ? composeFocus.open() : composeFocus.restoreFocused();
        if (!opened) return;
        // Posted work below runs only if nothing (pairing, Back, a fold) changed course since.
        int token = composeFocus.token();
        ensureFocusViews();
        updateFollowUpSource();
        styleFocusViews();
        if (focusMotion != null) focusMotion.cancel();
        // Where the card field sits now, before the page sinks; the editor grows from there.
        prompt.getGlobalVisibleRect(focusSource);
        focusEditor.setText(prompt.getText());
        focusEditor.setSelection(focusEditor.length());
        int notice = draftSendNotice();
        focusErrorWanted = notice != 0;
        focusError.setAccessibilityLiveRegion(notice != R.string.compose_send_unconfirmed
                || sendState.takeUnconfirmedAnnouncement()
                ? View.ACCESSIBILITY_LIVE_REGION_POLITE : View.ACCESSIBILITY_LIVE_REGION_NONE);
        if (focusErrorWanted) focusError.setText(notice);
        focusError.setVisibility(focusErrorWanted ? View.VISIBLE : View.GONE);
        focusImeVisible = false;
        focusLayer.setVisibility(View.VISIBLE);
        focusLayer.bringToFront();
        focusLayer.requestApplyInsets();
        layoutFocusCard();
        applyPageAccessibility();
        applyDockVisibility();
        registerFocusBack();
        showFocusKeyboard();
        boolean motionOff = !animate || readReducedMotion();
        if (motionOff) {
            applyFocusFraction(1f);
            composeFocus.expanded();
            return;
        }
        applyFocusFraction(0f);
        focusCard.post(() -> {
            // A collapse that started first must not be cancelled by this stale expand.
            if (composeFocus.current(token, ComposeFocusState.Phase.EXPANDING)) {
                runFocusMotion(1f, MotionPolicy.Kind.EXPAND);
            }
        });
    }

    /**
     * Focus the editor and ask for the keyboard once, if the editor is still open by then.
     * Whether a resize asks again is decided from the observed visibility alone (insets on
     * API 30+ and, on Android 10, posted readings of the root insets and visible frame, where
     * a dismissal counts only once no resize has run since the previous reading).
     */
    private void showFocusKeyboard() {
        int token = composeFocus.token();
        focusEditor.requestFocus();
        focusEditor.post(() -> {
            if (!composeFocus.editing() || composeFocus.token() != token) return;
            InputMethodManager keyboard =
                    (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            if (keyboard == null) return;
            keyboard.showSoftInput(focusEditor, InputMethodManager.SHOW_IMPLICIT);
        });
    }

    private void closeComposeFocus(boolean sent) {
        if (!(sent ? composeFocus.send() : composeFocus.cancel())) return;
        FOLLOW_UP_PREPARATION.detach(followUpPackListener);
        FOLLOW_UP_PREPARATION.cancel();
        followUpAnchor = null;
        if (composeFocus.returnsText()) copyFocusTextToPrompt();
        InputMethodManager keyboard =
                (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (keyboard != null) keyboard.hideSoftInputFromWindow(focusEditor.getWindowToken(), 0);
        focusEditor.clearFocus();
        unregisterFocusBack();
        applyPageAccessibility();
        // The layer is above everything, so a pairing request's prompt must not wait for a shrink.
        if (ComposeFocusState.collapsesInstantly(readReducedMotion(), pairingShowing())) {
            finishCollapseNow();
            return;
        }
        // Collapse toward the card field as it is now (the page may have scrolled or changed).
        if (prompt.isShown()) {
            screen.setScaleX(1f);
            screen.setScaleY(1f);
            prompt.getGlobalVisibleRect(focusSource);
            applyFocusFraction(focusFraction);
        }
        runFocusMotion(0f, MotionPolicy.Kind.COLLAPSE);
    }

    /**
     * A pairing request is showing: its Allow / Not now must not wait under the editor layer.
     * Open: close at once (collapsesInstantly). Already closing: end that collapse now.
     */
    private void putFocusAwayForPairing() {
        switch (composeFocus.pairingAction()) {
            case CLOSE:
                closeComposeFocus(false);
                break;
            case FINISH_COLLAPSE:
                finishCollapseNow();
                break;
            default:
                break;
        }
    }

    /** Cancel any collapse motion in flight and end it through the one cleanup. */
    private void finishCollapseNow() {
        if (focusMotion != null) focusMotion.cancel();
        endCollapse();
    }

    /** The one end of every collapse: animation end, no-motion close, and resize mid-close. */
    private void endCollapse() {
        applyFocusFraction(0f);
        finishComposeFocus();
    }

    private void finishComposeFocus() {
        if (!composeFocus.collapsed()) return;
        focusLayer.setVisibility(View.GONE);
        screen.setScaleX(1f);
        screen.setScaleY(1f);
        applyPageAccessibility();
        applyDockVisibility();
        // TalkBack returns to the ask field after Close; after Send it follows the answers,
        // and a pairing request keeps its own prompt focused.
        if (composeFocus.announcesAskField(pairingShowing())) {
            int token = composeFocus.token();
            // Move TalkBack's cursor itself, once the page is visible to it again.
            prompt.post(() -> {
                if (composeFocus.current(token, ComposeFocusState.Phase.CARD)
                        && composeFocus.announcesAskField(pairingShowing())) {
                    prompt.performAccessibilityAction(
                            AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null);
                }
            });
        }
    }

    /** One progress value (0 card, 1 focused) drives scrim, page and editor together. */
    private void runFocusMotion(float target, MotionPolicy.Kind kind) {
        if (focusMotion != null) focusMotion.cancel();
        // The end callback applies only to the phase this motion was started for.
        int token = composeFocus.token();
        ComposeFocusState.Phase phase = composeFocus.phase();
        float start = focusFraction;
        ValueAnimator motion = ValueAnimator.ofFloat(start, target);
        motion.setDuration(MotionPolicy.durationMs(kind, false));
        motion.setInterpolator(new DecelerateInterpolator(kind == MotionPolicy.Kind.EXPAND ? 1.5f : 1f));
        motion.addUpdateListener(animation -> applyFocusFraction((float) animation.getAnimatedValue()));
        motion.addListener(new AnimatorListenerAdapter() {
            private boolean cancelled;
            @Override public void onAnimationCancel(android.animation.Animator animation) {
                cancelled = true;
            }
            @Override public void onAnimationEnd(android.animation.Animator animation) {
                if (focusMotion == animation) focusMotion = null;
                if (cancelled || !composeFocus.current(token, phase)) return;
                if (target >= 1f) {
                    applyFocusFraction(target);
                    composeFocus.expanded();
                } else {
                    endCollapse();
                }
            }
        });
        focusMotion = motion;
        motion.start();
    }

    private void applyFocusFraction(float fraction) {
        focusFraction = fraction;
        if (focusLayer == null) return;
        focusScrim.setAlpha(MotionPolicy.scrimAlpha(fraction));
        float page = MotionPolicy.pageScale(fraction);
        screen.setScaleX(page);
        screen.setScaleY(page);
        focusCard.setAlpha(MotionPolicy.cardAlpha(fraction));
        int width = focusCard.getWidth(), height = focusCard.getHeight();
        if (fraction >= 1f || width == 0 || height == 0 || focusSource.isEmpty()) {
            focusCard.setTranslationX(0f);
            focusCard.setTranslationY(0f);
            focusCard.setScaleX(1f);
            focusCard.setScaleY(1f);
            return;
        }
        // Grow out of (and shrink back into) the ask field; read the card's live position so
        // the keyboard arriving mid-motion does not make it jump.
        focusCard.getLocationOnScreen(focusLocation);
        float baseX = focusLocation[0] - focusCard.getTranslationX();
        float baseY = focusLocation[1] - focusCard.getTranslationY();
        int[] rootOnScreen = new int[2];
        screen.getRootView().getLocationOnScreen(rootOnScreen);
        float sourceX = focusSource.left + rootOnScreen[0];
        float sourceY = focusSource.top + rootOnScreen[1];
        float scaleX = ComposeFocusLayout.sourceScale(focusSource.width(), width);
        float scaleY = ComposeFocusLayout.sourceScale(focusSource.height(), height);
        focusCard.setPivotX(0f);
        focusCard.setPivotY(0f);
        focusCard.setScaleX(MotionPolicy.lerp(scaleX, 1f, fraction));
        focusCard.setScaleY(MotionPolicy.lerp(scaleY, 1f, fraction));
        focusCard.setTranslationX(MotionPolicy.lerp(sourceX - baseX, 0f, fraction));
        focusCard.setTranslationY(MotionPolicy.lerp(sourceY - baseY, 0f, fraction));
    }

    /** Rotation, fold or resize: drop any motion in flight and rest where it was heading. */
    private void settleComposeFocus() {
        if (focusLayer == null) return;
        ComposeFocusState.Resize action = composeFocus.resizeAction();
        if (action == ComposeFocusState.Resize.NONE) return;
        boolean reissueIme = composeFocus.reissuesImeAfterResize(focusImeVisible);
        if (focusMotion != null) focusMotion.cancel();
        if (action == ComposeFocusState.Resize.FINISH_COLLAPSE) {
            // Same cleanup as the collapse animation's end, so TalkBack still returns to the field.
            finishCollapseNow();
            return;
        }
        // Android 10: the next hidden reading may be this resize settling, not the reader.
        if (Build.VERSION.SDK_INT < 30) focusImeSettle.resized();
        composeFocus.settle();
        styleFocusViews();
        layoutFocusCard();
        applyFocusFraction(1f);
        // The opening request went stale, or the keyboard was up and the system may drop it;
        // a keyboard the reader put away stays away.
        if (reissueIme) showFocusKeyboard();
    }

    /**
     * A pairing request's prompt is up (Allow / Not now on screen). Read from the request
     * flag, which renderPairing sets before any rule that asks, not from the view's
     * visibility, so the answer never lags the prompt being shown or hidden.
     */
    private boolean pairingShowing() {
        return pairing != null && PairingPrompt.showModal(pairingPending);
    }

    /** The only writer of the page's TalkBack visibility (pairing prompt and editor share it). */
    private void applyPageAccessibility() {
        if (screen == null) return;
        int mode = notesPageRoot != null || composeFocus.hidesPage(pairingShowing())
                ? View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                : View.IMPORTANT_FOR_ACCESSIBILITY_AUTO;
        screen.setImportantForAccessibility(mode);
        if (bottomDock != null) bottomDock.setImportantForAccessibility(mode);
    }

    /**
     * The only writer of the dock's visibility. It is hidden (INVISIBLE: no drawing, touches,
     * focus or TalkBack) while a pairing request shows, since it is in front of Allow / Not now
     * in the same root, and steps aside while words are typed outside it, so the dock never sits over the editor.
     */
    private void applyDockVisibility() {
        if (bottomDock == null) return;
        Configuration config = getResources().getConfiguration();
        boolean hardKeyboard = config.keyboard != Configuration.KEYBOARD_NOKEYS
                && config.hardKeyboardHidden == Configuration.HARDKEYBOARDHIDDEN_NO;
        boolean hidden = frontPageEnabled ? pairingShowing() || notesPageRoot != null
                : notesPageRoot != null || NotesSheet.dockHidden(pairingShowing(),
                        composeFocus.visible(), prompt != null && prompt.hasFocus(), pageImeVisible,
                        hardKeyboard);
        int visibility = hidden ? View.INVISIBLE : View.VISIBLE;
        if (bottomDock.getVisibility() != visibility) bottomDock.setVisibility(visibility);
        renderComposerNotice();
    }

    private void registerFocusBack() {
        if (Build.VERSION.SDK_INT < 33 || focusBackCallback != null) return;
        android.window.OnBackInvokedCallback callback = () -> {
            if (notesPageRoot != null) {
                dismissNotesLayer();
            } else closeComposeFocus(false);
        };
        focusBackCallback = callback;
        getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_OVERLAY, callback);
    }

    private void unregisterFocusBack() {
        if (Build.VERSION.SDK_INT < 33 || focusBackCallback == null) return;
        getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(
                (android.window.OnBackInvokedCallback) focusBackCallback);
        focusBackCallback = null;
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        // API 29-32 path; API 33+ uses the OnBackInvokedCallback registered while focused.
        if (notesPageRoot != null) {
            dismissNotesLayer();
            return;
        }
        if (composeFocus.editing()) {
            closeComposeFocus(false);
            return;
        }
        super.onBackPressed();
    }

    private LinearLayout pageRoot() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(themeColor(R.color.newspaper_paper));
        root.setPadding(dp(16), dp(12), dp(16), dp(12));
        // Full-screen sheets start below the status bar and end above the navigation bar,
        // like the Info sheet (fitsSystemWindows in gpu_link_info.xml).
        padForSystemBars(root);
        return root;
    }

    /**
     * Keep a full-screen sheet below the status bar and above the navigation bar while keeping
     * its own padding. (fitsSystemWindows would replace the 16 dp side padding with the insets.)
     */
    private static void padForSystemBars(View view) {
        final int left = view.getPaddingLeft();
        final int top = view.getPaddingTop();
        final int right = view.getPaddingRight();
        final int bottom = view.getPaddingBottom();
        view.setOnApplyWindowInsetsListener((v, insets) -> {
            v.setPadding(left + insets.getSystemWindowInsetLeft(),
                    top + insets.getSystemWindowInsetTop(),
                    right + insets.getSystemWindowInsetRight(),
                    bottom + insets.getSystemWindowInsetBottom());
            return insets;
        });
        view.requestApplyInsets();
    }

    private Button outlineButton(String label) {
        Button button = new Button(this);
        button.setText(label);
        button.setAllCaps(false);
        typography.body(button, typography.bodySp());
        styleChromeOutline(button);
        button.setMinHeight(dp(48));
        button.setMinimumHeight(dp(48));
        return button;
    }

    private LinearLayout pageBar(String title, String closeLabel, View.OnClickListener close) {
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        TextView heading = headingText(title);
        heading.setAccessibilityHeading(true);
        bar.addView(heading, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        Button exit = outlineButton(closeLabel);
        exit.setOnClickListener(close);
        bar.addView(exit, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        return bar;
    }

    private void showFullPage(Dialog dialog, LinearLayout root) {
        dialog.setContentView(root);
        Window window = dialog.getWindow();
        if (window != null) window.setWindowAnimations(0);
        dialog.show();
        if (window != null) {
            window.setLayout(WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT);
        }
        applyPaletteToDialog(dialog);
    }

    private void showModelSelection() {
        if (modelSelectionDialog != null && modelSelectionDialog.isShowing()) return;
        Dialog dialog = new Dialog(this, R.style.NewspaperDialogTheme);
        modelSelectionDialog = dialog;
        dialog.setOnDismissListener(ignored -> {
            if (modelSelectionDialog == dialog) {
                modelSelectionDialog = null;
                modelRows = null;
                modelSelectionNotice = null;
                modelRowPanes.clear();
                modelReadyHints.clear();
                modelToggles.clear();
                modelLabels.clear();
                modelMetaViews.clear();
            }
        });
        LinearLayout root = pageRoot();
        root.addView(pageBar(getString(R.string.model_selection_title),
                getString(R.string.close), view -> dialog.dismiss()));
        LinearLayout.LayoutParams ruleParams = ruleLayoutParams();
        ruleParams.topMargin = dp(12);
        root.addView(horizontalRule(), ruleParams);
        TextView note = bodyText(getString(R.string.model_selection_note));
        note.setPadding(0, dp(Space.L), 0, dp(Space.M));
        root.addView(note);
        modelSelectionNotice = stateText("");
        root.addView(modelSelectionNotice);
        ScrollView scroll = new ScrollView(this);
        modelRows = new LinearLayout(this);
        modelRows.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(modelRows);
        root.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        showFullPage(dialog, root);
        updateModelSelectionRows();
    }

    private List<String> groupedModelPanes() {
        List<String> available = paneNames(snapshot);
        List<String> result = new ArrayList<>();
        result.add("phone");
        for (String pane : available) {
            if (PaneKeys.extra(pane) && !PaneKeys.pc(pane)) result.add(pane);
        }
        result.add("gpu");
        for (String pane : available) {
            if (PaneKeys.extra(pane) && PaneKeys.pc(pane)) result.add(pane);
        }
        for (String pane : laneSelection.missingComputerExtras(available, readyPanes(snapshot))) {
            if (!result.contains(pane)) result.add(pane);
        }
        return result;
    }

    private String modelLabel(String pane, JSONObject view) {
        if ("phone".equals(pane)) {
            String model = PhoneByline.modelName(phoneSelectionModel(view));
            return model.isEmpty() ? getString(R.string.phone_heading) : model;
        }
        if ("gpu".equals(pane)) return leadTitle(view);
        String label = ModelDisplay.firstNonBlank(textField(view, "label"),
                textField(view, "model"));
        return label.isEmpty() ? PaneKeys.fallbackLabel(pane) : ModelDisplay.label(label);
    }

    private String phoneSelectionModel(JSONObject view) {
        JSONObject answer = view == null ? null : view.optJSONObject("answer");
        return PhoneByline.cardModel(textField(view, "model"), textField(answer, "model"),
                answer != null, answer != null && answerShown("phone", answer));
    }

    private String modelDetails(String pane, JSONObject view) {
        String model = "phone".equals(pane) ? phoneSelectionModel(view)
                : ModelDisplay.firstNonBlank(
                        PaneKeys.extra(pane) ? textField(view, "label") : "",
                        textField(view, "model"));
        String maker = "phone".equals(pane) ? PhoneByline.maker(model)
                : textField(view, "maker");
        String where = PaneKeys.shownWhere(pane, textField(view, "where"));
        StringBuilder details = new StringBuilder(
                ModelMaker.details("", ModelMaker.maker(maker, model), where));
        double fileMb = view == null ? Double.NaN : view.optDouble("file_mb", Double.NaN);
        if (Double.isFinite(fileMb) && fileMb >= 0) {
            if (details.length() > 0) details.append(" · ");
            details.append(fileMb == Math.rint(fileMb)
                    ? String.format(Locale.US, getString(R.string.model_size_whole_mb), fileMb)
                    : String.format(Locale.US, getString(R.string.model_size_decimal_mb), fileMb));
        }
        return details.toString();
    }

    private static String textField(JSONObject object, String key) {
        return object == null || object.isNull(key) ? "" : object.optString(key).trim();
    }

    private void addModelSection(String heading) {
        TextView section = headingText(heading);
        section.setAccessibilityHeading(true);
        section.setPadding(0, dp(Space.L), 0, dp(8));
        modelRows.addView(section);
        modelRows.addView(horizontalRule(), ruleLayoutParams());
    }

    private void addModelRow(String pane) {
        JSONObject view = paneOf(snapshot, pane);
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(Space.L), 0, dp(Space.L));
        LinearLayout details = new LinearLayout(this);
        details.setOrientation(LinearLayout.VERTICAL);
        TextView title = headingText(modelLabel(pane, view));
        details.addView(title);
        modelLabels.put(pane, title);
        TextView meta = stateText(modelDetails(pane, view));
        typography.tabular(meta);
        details.addView(meta);
        modelMetaViews.put(pane, meta);
        TextView ready = stateText("");
        details.addView(ready);
        modelReadyHints.put(pane, ready);
        row.addView(details, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        TextView toggle = bodyText("");
        keepColor(toggle);
        toggle.setGravity(Gravity.CENTER);
        toggle.setFocusable(true);
        toggle.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host,
                    AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName(android.widget.Switch.class.getName());
                info.setCheckable(true);
                info.setChecked(Boolean.TRUE.equals(host.getTag(R.id.model_toggle_selected)));
            }
            @Override public void onInitializeAccessibilityEvent(View host,
                    android.view.accessibility.AccessibilityEvent event) {
                super.onInitializeAccessibilityEvent(host, event);
                event.setClassName(android.widget.Switch.class.getName());
                event.setChecked(Boolean.TRUE.equals(host.getTag(R.id.model_toggle_selected)));
            }
        });
        toggle.setOnClickListener(tapped -> {
            List<String> available = groupedModelPanes();
            Map<String, Boolean> readyNow = readyPanes(snapshot);
            boolean next = !laneSelection.isOn(available, readyNow, pane);
            if (!laneSelection.set(available, readyNow, pane, next)) {
                setIfChanged(modelSelectionNotice, getString(R.string.model_selection_minimum));
                return;
            }
            setIfChanged(modelSelectionNotice, getString(R.string.model_selection_next_question));
            updateModelSelectionRows();
            if (!displayPinned && snapshot != null) syncModelViews(snapshot);
            showAskError();
            renderAnswers(true);
            updateButtons();
        });
        row.addView(toggle, new LinearLayout.LayoutParams(dp(64), dp(48)));
        modelToggles.put(pane, toggle);
        modelRows.addView(row);
        modelRows.addView(horizontalRule(), ruleLayoutParams());
    }

    private void updateModelSelectionRows() {
        if (modelSelectionDialog == null || !modelSelectionDialog.isShowing()
                || modelRows == null) return;
        List<String> grouped = groupedModelPanes();
        if (!grouped.equals(modelRowPanes)) {
            modelRowPanes.clear();
            modelRowPanes.addAll(grouped);
            modelReadyHints.clear();
            modelToggles.clear();
            modelLabels.clear();
            modelMetaViews.clear();
            modelRows.removeAllViews();
            addModelSection(getString(R.string.phone_heading));
            for (String pane : grouped) {
                if (PaneKeys.pc(pane)) continue;
                addModelRow(pane);
            }
            addModelSection(getString(R.string.gpu_heading_neutral));
            for (String pane : grouped) {
                if (PaneKeys.pc(pane)) addModelRow(pane);
            }
        }
        List<String> available = grouped;
        Map<String, Boolean> ready = readyPanes(snapshot);
        for (String pane : grouped) {
            JSONObject view = paneOf(snapshot, pane);
            TextView label = modelLabels.get(pane);
            if (label != null) setIfChanged(label, modelLabel(pane, view));
            TextView meta = modelMetaViews.get(pane);
            if (meta != null) setIfChanged(meta, modelDetails(pane, view));
            TextView hint = modelReadyHints.get(pane);
            if (hint != null) setIfChanged(hint, reachable && !offline
                    && view != null && view.optBoolean("ready")
                    ? getString(R.string.ready_to_ask) : getString(R.string.model_not_ready));
            TextView toggle = modelToggles.get(pane);
            if (toggle == null) continue;
            boolean on = laneSelection.isOn(available, ready, pane);
            GradientDrawable toggleBackground = new GradientDrawable();
            toggleBackground.setColor(parseHex(palette.selectionFill(on)));
            toggleBackground.setStroke(cardStrokePx(), themeColor(R.color.newspaper_stroke));
            toggle.setBackground(toggleBackground);
            setIfChanged(toggle, getString(on ? R.string.model_toggle_on : R.string.model_toggle_off));
            toggle.setTextColor(parseHex(palette.selectionText(on)));
            toggle.setTag(R.id.model_toggle_selected, on);
            toggle.setContentDescription(modelLabel(pane, view));
        }
    }

    private String issueDate(long askedAtMs) {
        return DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                .format(new Date(askedAtMs));
    }

    private void showHistory() {
        if (historyDialog != null && historyDialog.isShowing()) return;
        Dialog dialog = new Dialog(this, R.style.NewspaperDialogTheme);
        historyDialog = dialog;
        dialog.setOnDismissListener(ignored -> {
            historySearch.cancel();
            historyTopicRequestId.incrementAndGet();
            if (historyDialog == dialog) {
                historyDialog = null;
                historyRows = null;
                historyScroll = null;
                historySearchInput = null;
                historyTopicChipScroll = null;
                historyTopicChipRow = null;
                lastHistorySearchRows = null;
            }
        });
        LinearLayout root = pageRoot();
        root.setFocusableInTouchMode(true);
        root.addView(pageBar(getString(R.string.history_title), getString(R.string.close),
                view -> dialog.dismiss()));
        // Palette and typography follow the current theme.
        TextView note = bodyText(getString(R.string.history_subtitle));
        note.setPadding(0, dp(coverMode ? Space.XS : Space.M), 0, dp(coverMode ? Space.XS : Space.S));
        root.addView(note);
        EditText search = new EditText(this);
        search.setSaveEnabled(false);
        search.setInputType(EditorInfo.TYPE_CLASS_TEXT);
        search.setSingleLine(true);
        search.setMinHeight(dp(48));
        search.setMinimumHeight(dp(48));
        search.setHint(R.string.history_search);
        search.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        search.setOnEditorActionListener((view, actionId, event) -> {
            if (actionId != EditorInfo.IME_ACTION_SEARCH) return false;
            InputMethodManager keyboard = getSystemService(InputMethodManager.class);
            if (keyboard != null) keyboard.hideSoftInputFromWindow(view.getWindowToken(), 0);
            return true;
        });
        search.setPadding(dp(12), dp(Space.S), dp(12), dp(Space.S));
        search.setBackground(panelDrawable(palette.stroke()));
        typography.body(search, typography.bodySp());
        LinearLayout.LayoutParams searchParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        searchParams.bottomMargin = dp(coverMode ? Space.XS : Space.S);
        root.addView(search, searchParams);
        historySearchInput = search;
        historyTopicChipRow = new LinearLayout(this);
        historyTopicChipRow.setOrientation(LinearLayout.HORIZONTAL);
        historyTopicChipRow.setGravity(Gravity.CENTER_VERTICAL);
        historyTopicChipScroll = new HorizontalScrollView(this);
        historyTopicChipScroll.setHorizontalScrollBarEnabled(false);
        historyTopicChipScroll.setFillViewport(false);
        historyTopicChipScroll.setVisibility(View.GONE);
        historyTopicChipScroll.addView(historyTopicChipRow, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams chipScrollParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        chipScrollParams.bottomMargin = dp(coverMode ? Space.XS : Space.S);
        root.addView(historyTopicChipScroll, chipScrollParams);
        root.addView(horizontalRule(), ruleLayoutParams());
        ScrollView scroll = new ScrollView(this);
        historyScroll = scroll;
        lastHistorySearchRows = null;
        historyRows = new LinearLayout(this);
        historyRows.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(historyRows);
        root.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        Button clear = outlineButton(getString(R.string.history_clear_action));
        clear.setOnClickListener(view -> showAlert(new AlertDialog.Builder(this, R.style.LinkDialogTheme)
                .setTitle(R.string.history_clear_title)
                .setMessage(R.string.history_clear_message)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.history_clear_action, (confirmed, which) -> {
                    String currentId = latestRequestAtWallMs > 0
                            ? Long.toString(latestRequestAtWallMs) : "";
                    try {
                        String suppressed = historyStore.contains(currentId) ? currentId : "";
                        historyStore.clear(suppressed);
                        lastHistorySearchRows = null;
                        invalidateTopicScope(TopicGroupsCache.SCOPE_HISTORY);
                        writeTurnMemory(TurnMemory::clear);
                        suppressedIssueId = suppressed;
                    } catch (ClassCastException unreadable) {
                        // The history panel reports the unreadable store when it refreshes.
                    }
                    if (historySearchInput != null && historySearchInput.length() > 0) {
                        historySearchInput.setText("");
                    } else {
                        fillHistoryRows();
                    }
                    renderHistoryTopicChips();
                    fillFoldHistory();
                })));
        clear.setMinHeight(dp(48));
        LinearLayout.LayoutParams clearParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        clearParams.topMargin = dp(coverMode ? Space.XS : Space.M);
        root.addView(clear, clearParams);
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence value, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence value, int start, int before, int count) {
                runHistorySearch(value.toString(), scroll);
            }
            @Override public void afterTextChanged(Editable value) {}
        });
        showFullPage(dialog, root);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
                    | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        root.requestFocus();
        topicChipRow.resetSelection(TopicGroupsCache.SCOPE_HISTORY);
        fillHistoryRows();
        refreshHistoryTopics(dialog);
    }

    private void runHistorySearch(String text, ScrollView scroll) {
        historySearch.submit(text, () -> {
            lastHistorySearchRows = null;
            fillHistoryRows();
            if (scroll != null) scroll.scrollTo(0, 0);
        }, query -> {
            TurnMemory memory = openTurnMemory();
            List<TurnSearch.Match> matches = memory != null
                    ? memory.search(query, TurnSearch.Scope.HISTORY, SEARCH_RESULT_LIMIT)
                    : fallbackHistorySearch(query, historyStore.list(), SEARCH_RESULT_LIMIT);
            return SearchPresenter.historyRows(matches, historyStore::read, query);
        }, (query, rows) -> {
            if (historyDialog == null || !historyDialog.isShowing() || historyRows == null) return;
            lastHistorySearchRows = rows;
            renderHistorySearchRows(filterHistorySearchRows(rows));
            if (scroll != null) scroll.scrollTo(0, 0);
        });
    }

    private boolean hasActiveHistorySearch() {
        return historySearchInput != null
                && !SearchQuery.parse(historySearchInput.getText().toString()).isEmpty();
    }

    private List<SearchPresenter.HistoryRow> filterHistorySearchRows(
            List<SearchPresenter.HistoryRow> rows) {
        return TopicEntries.filterItems(topicChipRow, TopicGroupsCache.SCOPE_HISTORY,
                rows, row -> row.turn().id, id -> true);
    }

    private void rerenderHistoryList(boolean scrollTop) {
        if (historyRows == null) return;
        if (hasActiveHistorySearch()) {
            if (lastHistorySearchRows != null) {
                renderHistorySearchRows(filterHistorySearchRows(lastHistorySearchRows));
            }
        } else {
            fillHistoryRows();
        }
        if (scrollTop && historyScroll != null) historyScroll.scrollTo(0, 0);
    }

    private void invalidateTopicGroupsCache(String scope) {
        topicGroupsCache.invalidate(scope);
        TURN_MEMORY_IO.execute(() -> topicGroupsCache.invalidate(scope));
    }

    private void invalidateTopicScope(String scope) {
        if (TopicGroupsCache.SCOPE_HISTORY.equals(scope)) {
            historyTopicRequestId.incrementAndGet();
        } else if (scope.equals(TopicEntries.notebookScope(activeNotebookId))) {
            notebookTopicRequestId.incrementAndGet();
        }
        topicChipRow.invalidate(scope);
        invalidateTopicGroupsCache(scope);
    }

    private void refreshHistoryTopics(Dialog dialog) {
        if (dialog == null || historyDialog != dialog || !dialog.isShowing()
                || historyTopicChipScroll == null || historyTopicChipRow == null) return;
        List<HistoryStore.Issue> issues = NotebookTabs.readOrUnknown(historyStore::list);
        long token = historyTopicRequestId.incrementAndGet();
        if (issues == null || !TopicEntries.canCompute(issues.size())) {
            topicChipRow.invalidate(TopicGroupsCache.SCOPE_HISTORY);
            renderHistoryTopicChips();
            return;
        }
        renderHistoryTopicChips();
        TURN_MEMORY_IO.execute(() -> {
            if (historyTopicRequestId.get() != token) return;
            TurnMemory memory = openTurnMemory();
            List<TopicGroupsCache.Entry> entries = memory == null
                    ? Collections.emptyList()
                    : memory.historyTopicEntries(issues);
            if (historyTopicRequestId.get() != token) return;
            TopicGroupsCache.Request request =
                    topicChipRow.startRequest(TopicGroupsCache.SCOPE_HISTORY, entries);
            List<TopicClusters.Cluster> groups =
                    topicGroupsCache.getOrCompute(TopicGroupsCache.SCOPE_HISTORY, entries);
            if (historyTopicRequestId.get() != token) return;
            handler.post(() -> {
                if (isDestroyed() || historyTopicRequestId.get() != token
                        || historyDialog != dialog || !dialog.isShowing()
                        || historyTopicChipScroll == null || historyTopicChipRow == null) return;
                int previousSelection = topicChipRow.selectedIndex(TopicGroupsCache.SCOPE_HISTORY);
                if (!topicChipRow.applyResult(request, groups)) return;
                renderHistoryTopicChips();
                if (topicChipRow.selectedIndex(TopicGroupsCache.SCOPE_HISTORY) != previousSelection) {
                    rerenderHistoryList(false);
                }
            });
        });
    }

    private void renderHistoryTopicChips() {
        populateTopicChipRow(historyTopicChipScroll, historyTopicChipRow,
                TopicGroupsCache.SCOPE_HISTORY,
                historyDialog != null && historyDialog.isShowing(),
                chipIndex -> {
                    topicChipRow.select(TopicGroupsCache.SCOPE_HISTORY, chipIndex);
                    renderHistoryTopicChips();
                    rerenderHistoryList(true);
                });
    }

    private void refreshNotebookTopics(NotebookStore.Notebook notebook,
                                       List<NotebookStore.Note> rows) {
        if (notebook == null || notebookTopicChipScroll == null || notebookTopicChipRow == null) return;
        String notebookId = notebook.id;
        String scope = TopicEntries.notebookScope(notebookId);
        long token = notebookTopicRequestId.incrementAndGet();
        if (!TopicEntries.canCompute(rows.size())) {
            topicChipRow.invalidate(scope);
            renderNotebookTopicChips(scope);
            return;
        }
        renderNotebookTopicChips(scope);
        List<NotebookStore.Note> snapshotRows = new ArrayList<>(rows);
        TURN_MEMORY_IO.execute(() -> {
            if (notebookTopicRequestId.get() != token) return;
            TurnMemory memory = openTurnMemory();
            List<TopicGroupsCache.Entry> entries = memory == null
                    ? Collections.emptyList()
                    : memory.noteTopicEntries(notebook, snapshotRows);
            if (notebookTopicRequestId.get() != token) return;
            TopicGroupsCache.Request request = topicChipRow.startRequest(scope, entries);
            List<TopicClusters.Cluster> groups = topicGroupsCache.getOrCompute(scope, entries);
            if (notebookTopicRequestId.get() != token) return;
            handler.post(() -> {
                if (isDestroyed() || notebookTopicRequestId.get() != token
                        || !notebookId.equals(activeNotebookId)
                        || notebookTopicChipScroll == null || notebookTopicChipRow == null) return;
                int previousSelection = topicChipRow.selectedIndex(scope);
                if (!topicChipRow.applyResult(request, groups)) return;
                renderNotebookTopicChips(scope);
                int appliedSelection = topicChipRow.selectedIndex(scope);
                // Entry-set hashes cover ids only, so a text edit can move notes between
                // clusters while the same non-All chip stays selected; rebuild the rows then too.
                if (appliedSelection != previousSelection || appliedSelection != TopicFilter.ALL) {
                    renderNotebookNoteRows(latestNotebookRows);
                }
            });
        });
    }

    private void renderNotebookTopicChips(String scope) {
        if (notebookTopicChipScroll == null || notebookTopicChipRow == null) return;
        boolean split = notesPanes != null && NotesPageLayout.split(panel, formFactor.layout);
        boolean allowedVisible = (!notesPageEditor || split)
                && NotebookTabs.showNotes(notebookTabRow != null, notesPageEditor, notebookTab)
                && scope.equals(TopicEntries.notebookScope(activeNotebookId));
        populateTopicChipRow(notebookTopicChipScroll, notebookTopicChipRow, scope, allowedVisible,
                chipIndex -> {
                    String currentScope = TopicEntries.notebookScope(activeNotebookId);
                    if (!scope.equals(currentScope)) return;
                    topicChipRow.select(currentScope, chipIndex);
                    renderNotebookTopicChips(currentScope);
                    renderNotebookNoteRows(latestNotebookRows);
                    if (notebookRowsScroll != null) notebookRowsScroll.scrollTo(0, 0);
                });
    }

    private void populateTopicChipRow(HorizontalScrollView scroll, LinearLayout row, String scope,
                                      boolean allowedVisible, Consumer<Integer> onSelect) {
        if (scroll == null || row == null) return;
        List<TopicFilter.Chip> chips = topicChipRow.chips(scope);
        if (!TopicEntries.shouldShowChips(chips)) {
            row.removeAllViews();
            scroll.setVisibility(View.GONE);
            return;
        }
        if (!allowedVisible) {
            scroll.setVisibility(View.GONE);
            return;
        }
        String allLabel = getString(R.string.topic_filter_all);
        boolean reuse = row.getChildCount() == chips.size();
        for (int i = 0; reuse && i < chips.size(); i++) {
            View child = row.getChildAt(i);
            if (!(child instanceof TextView)
                    || !TopicEntries.chipLabel(chips.get(i), allLabel)
                            .contentEquals(((TextView) child).getText())) {
                reuse = false;
            }
        }
        if (reuse) {
            for (int i = 0; i < chips.size(); i++) {
                TextView chipView = (TextView) row.getChildAt(i);
                boolean selected = TopicEntries.isChipSelected(topicChipRow, scope, chips.get(i));
                chipView.setSelected(selected);
                styleTopicChip(chipView, selected);
                final int chipIndex = i;
                chipView.setOnClickListener(v -> onSelect.accept(chipIndex));
            }
            scroll.setVisibility(View.VISIBLE);
            return;
        }
        row.removeAllViews();
        for (int i = 0; i < chips.size(); i++) {
            TopicFilter.Chip chip = chips.get(i);
            boolean selected = TopicEntries.isChipSelected(topicChipRow, scope, chip);
            TextView view = topicChipView(TopicEntries.chipLabel(chip, allLabel), selected);
            final int chipIndex = i;
            view.setOnClickListener(v -> onSelect.accept(chipIndex));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            if (i < chips.size() - 1) params.setMarginEnd(dp(Space.S));
            row.addView(view, params);
        }
        scroll.setVisibility(View.VISIBLE);
        scroll.scrollTo(0, 0);
        if (typography.readerEnabled()) readerTextStyle.apply(row);
    }

    private TextView topicChipView(String label, boolean selected) {
        TextView chip = new TextView(this);
        chip.setText(label);
        typography.retry(chip);
        keepColor(chip);
        chip.setGravity(Gravity.CENTER);
        chip.setSingleLine(true);
        chip.setEllipsize(TextUtils.TruncateAt.END);
        chip.setMinHeight(dp(48));
        chip.setMinimumHeight(dp(48));
        chip.setMinWidth(dp(48));
        chip.setMinimumWidth(dp(48));
        chip.setPadding(dp(Space.M), dp(Space.S), dp(Space.M), dp(Space.S));
        chip.setFocusable(true);
        chip.setClickable(true);
        chip.setSelected(selected);
        chip.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host,
                    AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName(Button.class.getName());
                info.setSelected(host.isSelected());
            }
        });
        styleTopicChip(chip, selected);
        return chip;
    }

    private void styleTopicChip(TextView chip, boolean selected) {
        GradientDrawable background = new GradientDrawable();
        DesignTokens look = DesignTokens.active;
        if (selected) {
            background.setColor(parseHex(palette.selectionFill(true)));
            background.setStroke(cardStrokePx(), parseHex(palette.ink()));
            chip.setTextColor(parseHex(palette.selectionText(true)));
        } else {
            background.setColor(look != null ? parseHex(look.surface)
                    : parseHex(palette.selectionFill(false)));
            background.setStroke(cardStrokePx(),
                    parseHex(look != null ? look.hairline : palette.stroke()));
            chip.setTextColor(parseHex(palette.selectionText(false)));
        }
        if (look != null) {
            background.setCornerRadius(look.radiusDp * getResources().getDisplayMetrics().density);
        }
        chip.setBackground(background);
    }

    private void restyleTopicChipRowTypography(LinearLayout row) {
        if (row == null) return;
        for (int i = 0; i < row.getChildCount(); i++) {
            View child = row.getChildAt(i);
            if (child instanceof TextView) typography.retry((TextView) child);
        }
    }

    private void renderHistorySearchRows(List<SearchPresenter.HistoryRow> rows) {
        if (historyRows == null) return;
        historyRows.removeAllViews();
        if (rows.isEmpty()) {
            TextView empty = bodyText(getString(R.string.search_no_matches));
            empty.setPadding(0, dp(24), 0, 0);
            historyRows.addView(empty);
            if (typography.readerEnabled()) readerTextStyle.apply(historyRows);
            return;
        }
        for (SearchPresenter.HistoryRow item : rows) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(dp(8), dp(coverMode ? 12 : 16), dp(8), dp(coverMode ? 12 : 16));
            row.setMinimumHeight(dp(48));
            row.setFocusable(true);
            row.setClickable(true);
            String spokenQuestion = item.question().text().trim();
            row.setContentDescription(spokenQuestion.isEmpty()
                    ? getString(R.string.history_open_untitled_description,
                            issueDate(item.turn().askedAtMs))
                    : getString(R.string.history_open_description,
                            spokenQuestion, issueDate(item.turn().askedAtMs)));
            TextView date = stateText(issueDate(item.turn().askedAtMs));
            typography.tabular(date);
            row.addView(date);
            TextView headline = headingText("");
            headline.setText(highlighted(item.question()));
            headline.setMaxLines(2);
            headline.setEllipsize(TextUtils.TruncateAt.END);
            row.addView(headline);
            if (!item.snippet().text().isEmpty()) {
                TextView snippetView = bodyText("");
                snippetView.setText(highlighted(item.snippet()));
                snippetView.setMaxLines(coverMode ? 2 : 3);
                snippetView.setEllipsize(TextUtils.TruncateAt.END);
                snippetView.setPadding(0, dp(Space.XS), 0, 0);
                row.addView(snippetView);
            }
            if (!item.answeredBy().isEmpty()) {
                row.addView(stateText(getString(R.string.history_answered_by, item.answeredBy())));
            }
            row.setOnClickListener(view -> {
                if (historyDialog != null) historyDialog.dismiss();
                HistoryStore.Issue current = historyStore.read(item.turn().id);
                if (current != null) showBackIssue(current);
                else showTurnDetail(item.turn());
            });
            historyRows.addView(row);
            historyRows.addView(horizontalRule(), ruleLayoutParams());
        }
        if (typography.readerEnabled()) readerTextStyle.apply(historyRows);
    }

    private void showTurnDetail(TurnStore.Turn turn) {
        Dialog dialog = new Dialog(this, R.style.NewspaperDialogTheme);
        backIssueDialog = dialog;
        dialog.setOnDismissListener(ignored -> {
            if (backIssueDialog == dialog) backIssueDialog = null;
        });
        LinearLayout root = pageRoot();
        root.addView(pageBar(getString(R.string.app_name), getString(R.string.close),
                view -> dialog.dismiss()));
        LinearLayout.LayoutParams lineParams = ruleLayoutParams();
        lineParams.topMargin = dp(Space.M);
        root.addView(horizontalRule(), lineParams);
        ScrollView scroll = new ScrollView(this);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        TextView date = stateText(getString(readerCopy(
                R.string.history_back_issue_date, R.string.reader_back_issue_date),
                issueDate(turn.askedAtMs)));
        typography.tabular(date);
        date.setPadding(0, dp(Space.M), 0, 0);
        page.addView(date);
        TextView headline = historyQuestionHeadline(getString(R.string.you_asked, turn.question));
        headline.setPadding(0, dp(Space.S), 0, dp(Space.M));
        page.addView(headline);
        for (SearchPresenter.TurnLaneDetail lane : SearchPresenter.turnLanes(turn)) {
            LinearLayout card = savedBox();
            card.addView(labelText(paneKicker(lane.pane(), ComputerWords.COMPUTER)));
            card.addView(headingText(lane.label()));
            TextView stateView = stateText(turnLaneStateLabel(lane));
            typography.tabular(stateView);
            applyTone(stateView);
            keepColor(stateView);
            card.addView(stateView);
            if (!lane.text().isEmpty()) {
                TextView answer = bodyText("");
                answer.setTextIsSelectable(true);
                setMarkdownAnswer(answer, lane.text());
                LinearLayout.LayoutParams bodyParams = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                bodyParams.topMargin = dp(Space.S);
                card.addView(answer, bodyParams);
            }
            putWrapCard(page, card, LaneCardLayout.MIN_LANE_DP, LaneCardLayout.CARD_GAP_DP);
        }
        scroll.addView(page);
        root.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        showFullPage(dialog, root);
    }

    private String turnLaneStateLabel(SearchPresenter.TurnLaneDetail lane) {
        String state = lane.state() == null ? "" : lane.state().trim();
        return switch (state.toLowerCase(Locale.ROOT)) {
            case "done" -> getString(R.string.answer_done);
            case "failed" -> getString(R.string.ledger_state_failed);
            case "cancelled" -> getString(R.string.answer_stopped);
            case "pending", "" -> getString(R.string.answer_waiting);
            default -> state;
        };
    }

    private TextView columnHeading(int kicker) {
        TextView heading = labelText(getString(kicker));
        heading.setTag(kicker);
        heading.setTextColor(parseHex(palette.label()));
        heading.setPadding(0, 0, 0, dp(Space.S));
        heading.setAccessibilityHeading(true);
        return heading;
    }

    /** Column headings follow the device band: the kicker, then the live phone or computer name. */
    private void refreshColumnHeadings() {
        refreshColumnHeading(columnHeadingPhone, devicePhoneName);
        refreshColumnHeading(columnHeadingComputer, deviceComputerName);
    }

    private void refreshColumnHeading(TextView heading, TextView name) {
        if (heading == null || !(heading.getTag() instanceof Integer)) return;
        String kicker = getString((Integer) heading.getTag());
        String value = name == null ? "" : name.getText().toString().trim();
        String text = value.isEmpty() || value.equalsIgnoreCase(kicker) ? kicker : kicker + " · " + value;
        setIfChanged(heading, text);
    }

    /** Fold inner: the newest saved questions under the scoreboard, hidden when there are none. */
    private void fillFoldHistory() {
        if (foldHistory == null) return;
        foldHistory.removeAllViews();
        List<HistoryStore.Issue> issues = historyStore.list();
        foldHistory.setVisibility(issues.isEmpty() ? View.GONE : View.VISIBLE);
        if (issues.isEmpty()) return;
        foldHistory.addView(labelText(getString(R.string.history_title)));
        for (int i = 0; i < Math.min(4, issues.size()); i++) {
            HistoryStore.Issue issue = issues.get(i);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(0, dp(Space.S), 0, dp(Space.S));
            TextView date = stateText(issueDate(issue.askedAtMs));
            typography.tabular(date);
            date.setTextColor(parseHex(palette.label()));
            row.addView(date);
            TextView line = bodyText(issue.question);
            line.setMaxLines(2);
            line.setEllipsize(TextUtils.TruncateAt.END);
            row.addView(line);
            row.setMinimumHeight(dp(ThumbBarPolicy.MIN_TOUCH_TARGET_DP));
            row.setFocusable(true);
            row.setClickable(true);
            BackIssue mapped = BackIssue.from(issue);
            String savedHeadline = mapped.headline == null ? "" : mapped.headline.trim();
            row.setContentDescription(savedHeadline.isEmpty()
                    ? getString(R.string.history_open_untitled_description, issueDate(issue.askedAtMs))
                    : getString(R.string.history_open_description, savedHeadline,
                            issueDate(issue.askedAtMs)));
            final HistoryStore.Issue opened = issue;
            row.setOnClickListener(view -> showBackIssue(opened));
            foldHistory.addView(row);
        }
    }

    private void fillHistoryRows() {
        if (historyRows == null) return;
        historyRows.removeAllViews();
        List<HistoryStore.Issue> issues = NotebookTabs.readOrUnknown(historyStore::list);
        if (issues == null || issues.isEmpty()) {
            TextView empty = bodyText(getString(issues == null
                    ? R.string.notebook_not_measured : R.string.history_empty));
            empty.setPadding(0, dp(24), 0, 0);
            historyRows.addView(empty);
            if (typography.readerEnabled()) readerTextStyle.apply(historyRows);
            return;
        }
        List<HistoryStore.Issue> filtered = TopicEntries.filterItems(
                topicChipRow, TopicGroupsCache.SCOPE_HISTORY, issues, issue -> issue.id, id -> true);
        if (filtered.isEmpty()) {
            TextView empty = bodyText(getString(R.string.search_no_matches));
            empty.setPadding(0, dp(24), 0, 0);
            historyRows.addView(empty);
            if (typography.readerEnabled()) readerTextStyle.apply(historyRows);
            return;
        }
        for (HistoryStore.Issue issue : filtered) {
            BackIssue mapped = BackIssue.from(issue);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(dp(8), dp(16), dp(8), dp(16));
            row.setFocusable(true);
            row.setClickable(true);
            String savedHeadline = mapped.headline == null ? "" : mapped.headline.trim();
            row.setContentDescription(savedHeadline.isEmpty()
                    ? getString(R.string.history_open_untitled_description,
                            issueDate(issue.askedAtMs))
                    : getString(R.string.history_open_description,
                            savedHeadline, issueDate(issue.askedAtMs)));
            TextView date = stateText(issueDate(issue.askedAtMs));
            typography.tabular(date);
            row.addView(date);
            TextView headline = historyQuestionHeadline(mapped.headline);
            row.addView(headline);
            row.addView(stateText(getString(R.string.history_answered_by, mapped.answeredBy)));
            if (!issue.sourceId.isEmpty()) {
                TextView link = stateText(getString(R.string.history_linked_refresh));
                link.setTextColor(themeColor(R.color.you_asked_label));
                row.addView(link);
            }
            final HistoryStore.Issue opened = issue;
            row.setOnClickListener(view -> {
                if (historyDialog != null) historyDialog.dismiss();
                showBackIssue(opened);
            });
            historyRows.addView(row);
            historyRows.addView(horizontalRule(), ruleLayoutParams());
        }
        if (typography.readerEnabled()) readerTextStyle.apply(historyRows);
    }

    private LinearLayout savedBox() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(LaneCardLayout.CARD_PADDING_DP);
        box.setPadding(pad, pad, pad, pad);
        box.setBackground(panelDrawable(palette.stroke()));
        enableSmoothGrowth(box);
        return box;
    }

    private LinearLayout savedArticle(HistoryStore.Lane lane) {
        LinearLayout card = savedBox();
        // A saved answer keeps the noun of the computer that wrote it, when known.
        String laneWhere = PaneKeys.archivedWhere(lane.where);
        String laneComputer = PaneKeys.archivedComputer(lane.where);
        TextView kicker = labelText(paneKicker(lane.pane, laneComputer));
        card.addView(kicker);
        card.addView(headingText(HistoryDisplay.label(lane)));
        String savedMaker = HistoryDisplay.maker(lane);
        String byline = savedMaker.isEmpty() ? laneWhere
                : laneWhere.isEmpty() ? savedMaker : savedMaker + " · " + laneWhere;
        TextView bylineView = bylineText(byline);
        card.addView(bylineView);
        TextView stateView = stateText(lane.state);
        typography.tabular(stateView);
        applyTone(stateView);
        keepColor(stateView);
        card.addView(stateView);
        if (lane.truncated) {
            TextView excerpt = stateText(getString(R.string.history_answer_shortened));
            typography.tabular(excerpt);
            card.addView(excerpt);
        }
        TextView answer = bodyText("");
        answer.setTextIsSelectable(true);
        setMarkdownAnswer(answer, AnswerDisplay.text(lane.pane, lane.text));
        LinearLayout.LayoutParams bodyParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        bodyParams.topMargin = dp(Space.S);
        card.addView(answer, bodyParams);
        return card;
    }

    private void showBackIssue(HistoryStore.Issue saved) {
        BackIssue issue = BackIssue.from(saved);
        Dialog dialog = new Dialog(this, R.style.NewspaperDialogTheme);
        backIssueDialog = dialog;
        dialog.setOnDismissListener(ignored -> {
            if (backIssueDialog == dialog) backIssueDialog = null;
        });
        LinearLayout root = pageRoot();
        root.addView(pageBar(getString(R.string.app_name), getString(R.string.close),
                view -> dialog.dismiss()));
        LinearLayout.LayoutParams lineParams = ruleLayoutParams();
        lineParams.topMargin = dp(Space.M);
        root.addView(horizontalRule(), lineParams);
        ScrollView scroll = new ScrollView(this);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        TextView date = stateText(getString(readerCopy(
                R.string.history_back_issue_date, R.string.reader_back_issue_date),
                        issueDate(saved.askedAtMs)));
        typography.tabular(date);
        date.setPadding(0, dp(Space.M), 0, 0);
        page.addView(date);
        TextView headline = historyQuestionHeadline(issue.headline);
        headline.setPadding(0, dp(Space.S), 0, dp(Space.M));
        page.addView(headline);
        if (!saved.sourceId.isEmpty()) {
            TextView linked = stateText(getString(R.string.history_linked_refresh));
            linked.setTextColor(themeColor(R.color.you_asked_label));
            keepColor(linked);
            page.addView(linked);
        }
        Button refresh = outlineButton(getString(R.string.history_refresh));
        typography.retry(refresh);
        refresh.setContentDescription(getString(R.string.history_refresh_description));
        refresh.setEnabled(HistoryRefresh.canRefresh(saved));
        final HistoryStore.Issue target = saved;
        refresh.setOnClickListener(view -> refreshHistoryIssue(target, dialog));
        LinearLayout.LayoutParams refreshParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        refreshParams.topMargin = dp(8);
        refreshParams.bottomMargin = dp(Space.M);
        Button followUp = outlineButton(getString(R.string.follow_up));
        followUp.setOnClickListener(view -> beginFollowUp(saved, "", dialog));
        refreshParams.width = LinearLayout.LayoutParams.MATCH_PARENT;
        page.addView(followUpActions(refresh, followUp), refreshParams);
        addThenVersusNow(page, saved);
        LinearLayout timing = savedBox();
        TextView savedTimingKicker = labelText(getString(readerCopy(
                R.string.timing_label, R.string.reader_timing_label)));
        timing.addView(savedTimingKicker);
        TextView savedTimingCount = elapsedText(issue.elapsed);
        timing.addView(savedTimingCount);
        if (!issue.elapsedLabel.isEmpty()) {
            timing.addView(stateText(issue.elapsedLabel));
        }
        LinearLayout timingRows = new LinearLayout(this);
        timingRows.setOrientation(LinearLayout.VERTICAL);
        timingRows.setPadding(0, dp(Space.S), 0, 0);
        fillTimingRows(timingRows, issue.timing);
        timing.addView(timingRows);
        timing.setMinimumHeight(dp(BACK_ISSUE_TIMING_MIN_DP));
        if (compactLayout) {
            page.addView(timing, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));
            for (HistoryStore.Lane lane : issue.lanes) {
                putWrapCard(page, savedArticle(lane), LaneCardLayout.MIN_LANE_DP,
                        LaneCardLayout.CARD_GAP_DP);
            }
        } else {
            LinearLayout columns = new LinearLayout(this);
            LinearLayout left = new LinearLayout(this);
            left.setOrientation(LinearLayout.VERTICAL);
            LinearLayout right = new LinearLayout(this);
            right.setOrientation(LinearLayout.VERTICAL);
            columns.addView(left, new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 0.42f));
            LinearLayout.LayoutParams rightParams = new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 0.58f);
            rightParams.leftMargin = dp(LaneCardLayout.CARD_GAP_DP);
            columns.addView(right, rightParams);
            page.addView(columns);
            left.addView(timing, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));
            LinearLayout archive = savedBox();
            archive.addView(headingText(getString(readerCopy(
                    R.string.history_archive_label, R.string.reader_archive_label))));
            TextView archiveDate = bodyText(issueDate(saved.askedAtMs));
            typography.tabular(archiveDate);
            archive.addView(archiveDate);
            archive.addView(bodyText(getString(R.string.history_answered_by, issue.answeredBy)));
            putWrapCard(left, archive, BACK_ISSUE_ARCHIVE_MIN_DP, LaneCardLayout.CARD_GAP_DP);
            for (HistoryStore.Lane lane : issue.lanes) {
                if ("phone".equals(lane.pane)) {
                    putWrapCard(right, savedArticle(lane), LaneCardLayout.MIN_LANE_DP, 0);
                }
            }
            for (HistoryStore.Lane lane : issue.lanes) {
                if ("gpu".equals(lane.pane)) {
                    putWrapCard(right, savedArticle(lane), LaneCardLayout.MIN_LANE_DP,
                            saved.lanes.stream().anyMatch(item -> "phone".equals(item.pane))
                                    ? LaneCardLayout.CARD_GAP_DP : 0);
                }
            }
            int extra = 0;
            for (HistoryStore.Lane lane : issue.lanes) {
                if (!PaneKeys.extra(lane.pane)) continue;
                putWrapCard(extra % 2 == 0 ? left : right, savedArticle(lane),
                        LaneCardLayout.MIN_LANE_DP, LaneCardLayout.CARD_GAP_DP);
                extra++;
            }
        }
        LinearLayout summary = savedBox();
        summary.addView(headingText(getString(readerCopy(
                R.string.summary_label, R.string.reader_summary_label))));
        TextView summaryLine = stateText(getString(R.string.history_answered_by, issue.answeredBy));
        typography.tabular(summaryLine);
        summary.addView(summaryLine);
        putWrapCard(page, summary, BACK_ISSUE_SUMMARY_MIN_DP, LaneCardLayout.CARD_GAP_DP);
        scroll.addView(page);
        root.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        showFullPage(dialog, root);
    }

    private LinearLayout followUpActions(Button first, Button second) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.addView(first, weightedTouchParams());
        LinearLayout.LayoutParams secondParams = weightedTouchParams();
        secondParams.setMarginStart(dp(Space.S));
        row.addView(second, secondParams);
        return row;
    }

    private boolean canFollowUp(PaneViews article) {
        return latestRequestAtWallMs > 0 && article != null
                && "done".equals(article.lastRenderedState)
                && !article.rawAnswer.trim().isEmpty()
                && article.renderedAnswerId.equals(latestRequestIds.get(article.pane));
    }

    private HistoryStore.Issue liveFollowUpAnchor(String pane) {
        PaneViews article = paneViews.get(pane);
        if (!canFollowUp(article)) return null;
        String id = Long.toString(latestRequestAtWallMs);
        archiveQuestion(true);
        HistoryStore.Issue saved = historyStore.read(id);
        if (saved != null && saved.lanes.stream().anyMatch(lane -> lane.pane.equals(pane))) {
            return saved;
        }
        HistoryStore.Lane lane = new HistoryStore.Lane(pane, article.heading.getText().toString(),
                "", "", "done", article.rawAnswer, 0);
        return new HistoryStore.Issue(id, latestRequestAtWallMs, typedQuestion(lastSubmittedQuestion),
                "", "", Collections.singletonList(lane), false, "", latestNotebookId, latestParentId());
    }

    private void beginFollowUp(HistoryStore.Issue anchor, String pane, Dialog dialog) {
        if (!ComposeFocusState.mayOpen(pairingShowing())) return;
        followUpAnchor = anchor;
        followUpPane = pane;
        followUpSource = FollowUpContext.Source.CHAIN;
        followUpNotebookId = "";
        dialog.dismiss();
        if (historyDialog != null) historyDialog.dismiss();
        openComposeFocus(true);
    }

    private void chooseFollowUpSource() {
        List<NotebookStore.Notebook> books = notebookStore.notebooks();
        List<String> labels = new ArrayList<>();
        labels.add(getString(R.string.follow_up_chain));
        labels.add(getString(R.string.follow_up_history));
        for (NotebookStore.Notebook book : books) {
            labels.add(getString(R.string.follow_up_notebook, book.title));
        }
        showAlert(new AlertDialog.Builder(this, R.style.LinkDialogTheme)
                .setTitle(R.string.follow_up)
                .setItems(labels.toArray(new String[0]), (dialog, choice) -> {
                    if (followUpAnchor == null) return;
                    followUpSource = choice == 0 ? FollowUpContext.Source.CHAIN
                            : choice == 1 ? FollowUpContext.Source.HISTORY : FollowUpContext.Source.NOTEBOOK;
                    followUpNotebookId = choice >= 2 ? books.get(choice - 2).id : "";
                    updateFollowUpSource();
                    layoutFocusCard();
                    focusEditor.post(this::showFocusKeyboard);
                }));
    }

    private void updateFollowUpSource() {
        focusFollowUpSource.setVisibility(followUpAnchor == null ? View.GONE : View.VISIBLE);
        focusCard.setAccessibilityPaneTitle(getString(followUpAnchor == null
                ? R.string.compose_focus_title : R.string.follow_up));
        if (followUpAnchor == null) return;
        NotebookStore.Notebook book = followUpSource == FollowUpContext.Source.NOTEBOOK
                ? notebookStore.notebooks().stream()
                        .filter(item -> item.id.equals(followUpNotebookId)).findFirst().orElse(null)
                : null;
        if (followUpSource == FollowUpContext.Source.NOTEBOOK && book == null) {
            followUpSource = FollowUpContext.Source.CHAIN;
            followUpNotebookId = "";
        }
        focusFollowUpSource.setText(book != null ? getString(R.string.follow_up_notebook, book.title)
                : getString(followUpSource == FollowUpContext.Source.HISTORY
                        ? R.string.follow_up_history : R.string.follow_up_chain));
    }

    private void refreshHistoryIssue(HistoryStore.Issue saved, Dialog dialog) {
        String payload = HistoryRefresh.payload(saved);
        if (payload.isEmpty()) {
            error.setText(R.string.history_refresh_not_sent);
            applyErrorView();
            return;
        }
        if (dialog != null) dialog.dismiss();
        if (historyDialog != null) historyDialog.dismiss();
        clearCompactValidationError();
        if (sendQuestion(payload, false)) {
            pendingRefreshSourceId = HistoryRefresh.rootId(saved);
            pendingRefreshQuestion = payload;
            return;
        }
        if (error.getText() == null || error.getText().length() == 0) {
            error.setText(R.string.history_refresh_not_sent);
        }
        applyErrorView();
    }

    private void addThenVersusNow(LinearLayout page, HistoryStore.Issue saved) {
        List<HistoryStore.Issue> issues = NotebookTabs.readOrUnknown(historyStore::list);
        if (issues == null) {
            page.addView(bodyText(getString(R.string.notebook_not_measured)));
            return;
        }
        HistoryStore.Issue thenIssue = HistoryRefresh.originalOf(issues, saved);
        HistoryStore.Issue nowIssue = saved.sourceId.isEmpty()
                ? HistoryRefresh.latestRefresh(issues, saved) : saved;
        if (thenIssue == null || nowIssue == null || thenIssue.id.equals(nowIssue.id)) return;
        TextView heading = headingText(getString(R.string.history_then_vs_now));
        heading.setAccessibilityHeading(true);
        heading.setPadding(0, dp(8), 0, dp(8));
        typography.headline(heading, typography.headingSp());
        page.addView(heading);
        for (HistoryRefresh.LaneCompare row : HistoryRefresh.compare(thenIssue, nowIssue)) {
            page.addView(thenNowCard(row), new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));
            ((LinearLayout.LayoutParams) page.getChildAt(page.getChildCount() - 1)
                    .getLayoutParams()).bottomMargin = dp(LaneCardLayout.CARD_GAP_DP);
        }
    }

    private LinearLayout thenNowCard(HistoryRefresh.LaneCompare row) {
        LinearLayout card = savedBox();
        // The two saved runs may have used different computers.
        TextView kicker = labelText(paneKicker(row.pane, ComputerWords.COMPUTER));
        card.addView(kicker);
        card.addView(thenNowBlock(row.pane, getString(R.string.history_then),
                row.thenLabel,
                row.presentThen ? row.thenState : getString(R.string.history_not_asked_then),
                row.presentThen ? row.thenText : "",
                row.thenTone));
        card.addView(thenNowBlock(row.pane, getString(R.string.history_now),
                row.nowLabel,
                row.presentNow ? row.nowState : getString(R.string.history_not_asked_now),
                row.presentNow ? row.nowText : "",
                row.nowTone));
        return card;
    }

    private LinearLayout thenNowBlock(String pane, String heading, String modelLabel, String state,
                                      String body, UiPalette.Tone tone) {
        LinearLayout block = new LinearLayout(this);
        block.setOrientation(LinearLayout.VERTICAL);
        block.setPadding(0, dp(8), 0, 0);
        TextView label = labelText(heading);
        label.setAccessibilityHeading(true);
        block.addView(label);
        if (modelLabel != null && !modelLabel.isEmpty()) {
            block.addView(headingText(modelLabel));
        }
        TextView stateView = stateText(state);
        typography.tabular(stateView);
        stateView.setTextColor(parseHex(palette.colorForTone(tone)));
        keepColor(stateView);
        block.addView(stateView);
        if (!body.isEmpty()) {
            TextView answer = bodyText("");
            answer.setTextIsSelectable(true);
            setMarkdownAnswer(answer, AnswerDisplay.text(pane, body));
            block.addView(answer);
        }
        return block;
    }

    private void showInfo() {
        showInfo(false);
    }

    private void showInfo(boolean displaySection) {
        if (infoDialog != null && infoDialog.isShowing()) {
            if (displaySection) scrollInfoToDisplay(infoDialog);
            return;
        }
        Dialog dialog = new Dialog(this, R.style.InfoDialogTheme);
        infoDialog = dialog;
        infoPcConnection = Connection.UNKNOWN;
        dialog.setOnDismissListener(ignored -> {
            View content = dialog.findViewById(R.id.info_content);
            content.setTag(R.id.info_content, null);
            if (infoDialog == dialog) infoDialog = null;
            if (frontThumbBar != null) {
                frontThumbBar.setSelectedDestination(ThumbBarPolicy.Destination.ASK);
            }
        });
        dialog.setContentView(R.layout.gpu_link_info);
        typography.defaults(dialog.getWindow().getDecorView());
        populateInfo(dialog);
        dialog.findViewById(R.id.info_close).setOnClickListener(view -> dialog.dismiss());
        Window window = dialog.getWindow();
        if (window != null) window.setWindowAnimations(0);
        dialog.show();
        if (window != null) {
            window.setLayout(WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT);
        }
        applyPaletteToDialog(dialog);
        if (displaySection) scrollInfoToDisplay(dialog);
    }

    private void populateInfo(Dialog dialog) {
        typography.headline(dialog.findViewById(R.id.info_page_title), typography.headingSp());
        JSONObject phone = snapshot == null ? null : snapshot.optJSONObject("phone");
        JSONObject gpu = snapshot == null ? null : snapshot.optJSONObject("gpu");
        JSONObject link = gpu == null ? null : gpu.optJSONObject("link");
        JSONObject pc = link == null ? null : link.optJSONObject("pc");
        SettingsPcState pcState = SettingsPcState.from(link != null, pc != null,
                link != null && link.optJSONObject("pending") != null,
                link != null && "closed".equals(link.optString("enrol")),
                pcLabel(gpu), pcFingerprint(pc), pcConnection(gpu), reachable);
        Map<String, String> models = infoModelLabels();
        List<String> panes = new ArrayList<>(models.keySet());
        List<String> modelReadiness = new ArrayList<>();
        for (String pane : panes) {
            modelReadiness.add(infoModelReadiness(pane, paneOf(snapshot, pane)));
        }
        String name = pc == null ? pcWords(R.string.info_no_pc)
                : pcLabel(gpu).isEmpty() ? pcWords(R.string.pc) : pcLabel(gpu);
        Connection status = SettingsPcState.infoConnection(pcState.connection, cableConnected, offline);
        List<InfoSections.Section> sections = InfoSections.build(name,
                pc == null ? "" : pcFingerprint(pc), infoPcStatus(status),
                infoPairingStatus(pcState.pairing), "", false,
                models.values().toArray(new String[0]), modelReadiness.toArray(new String[0]),
                appVersionName(), getString(R.string.info_text_size_value,
                        Math.round(getResources().getConfiguration().fontScale * 100f)),
                getString(InfoSections.themeCaption(DesignTokens.active == DesignTokens.OPTION_C,
                        uiSettings.themePreference())),
                getString(R.string.info_layout), getString(R.string.info_pair_again),
                pcWords(R.string.forget_pc),
                InfoSections.readerRows(uiSettings, getString(R.string.reader_mode),
                        getString(R.string.reader_mode_description), this::getString),
                InfoSections.credits(this::getString),
                new InfoSections.Copy(getString(R.string.info_section_computer),
                        getString(R.string.info_section_models), getString(R.string.info_section_display),
                        getString(R.string.info_field_name), getString(R.string.info_field_id),
                        getString(R.string.info_field_status), getString(R.string.info_field_pairing),
                        getString(R.string.info_field_pairing_setup),
                        getString(R.string.info_field_app_version),
                        getString(R.string.info_pair_again), getString(R.string.forget_pc),
                        getString(R.string.info_field_text_size),
                        getString(R.string.info_field_theme), getString(R.string.info_layout)));
        LinearLayout content = dialog.findViewById(R.id.info_content);
        content.removeAllViews();
        if (layoutPreference == null) layoutPreference = new LayoutPreference(getPreferences(MODE_PRIVATE));
        Map<String, Consumer<String>> modelRows = InfoPageBuilder.build(this, content, sections, panes, typography,
                themeColor(R.color.newspaper_ink), themeColor(R.color.newspaper_paper),
                themeColor(R.color.you_asked_label),
                themeColor(R.color.newspaper_stroke), layoutPreference.get(), this::selectDisplayLayout,
                new InfoPageBuilder.ReaderListener() {
                    @Override public void changeMode(boolean enabled) {
                        uiSettings.setReaderMode(enabled);
                        applyReaderPreference(dialog, enabled
                                ? uiSettings.readerFont().viewId : R.id.reader_mode_toggle);
                    }

                    @Override public void selectFont(UiSettings.ReaderFont font) {
                        if (font == uiSettings.readerFont()) return;
                        uiSettings.setReaderFont(font);
                        applyReaderPreference(dialog, font.viewId);
                    }

                    @Override public void openFontLicenses() {
                        showFontLicenses();
                    }
                });
        content.setTag(R.id.info_content, (Runnable) () -> {
            if (!models.equals(infoModelLabels())) {
                ScrollView scroll = (ScrollView) content.getParent();
                int scrollY = scroll.getScrollY();
                rebuildInfo(dialog);
                scroll.post(() -> scroll.scrollTo(0, scrollY));
            } else {
                modelRows.forEach((pane, setValue) ->
                        setValue.accept(infoModelReadiness(pane, paneOf(snapshot, pane))));
            }
        });
        TextView forgetError = new TextView(this);
        forgetError.setId(R.id.info_forget_error);
        forgetError.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        forgetError.setTextColor(themeColor(R.color.newspaper_error));
        View forgetPc = dialog.findViewById(R.id.info_forget_pc);
        LinearLayout pairingRows = (LinearLayout) forgetPc.getParent();
        pairingRows.addView(forgetError, pairingRows.indexOfChild(forgetPc) + 1);
        forgetPc.setFilterTouchesWhenObscured(true);
        forgetPc.setOnClickListener(view -> showForgetConfirmation(dialog));
        View pairAgain = dialog.findViewById(R.id.info_pair_again);
        pairAgain.setFilterTouchesWhenObscured(true);
        pairAgain.setOnClickListener(view -> {
            dialog.dismiss();
            JSONObject currentGpu = snapshot == null ? null : snapshot.optJSONObject("gpu");
            JSONObject currentLink = currentGpu == null ? null : currentGpu.optJSONObject("link");
            if (currentLink != null && currentLink.optJSONObject("pending") != null) {
                if (pairing != null) pairing.requestFocus();
            } else {
                showAlert(new AlertDialog.Builder(this, R.style.LinkDialogTheme)
                        .setMessage(R.string.info_replace_pc_steps)
                        .setPositiveButton(R.string.close, null));
            }
        });
        updateInfoPcRows(dialog, gpu, pcConnection(gpu));
        TextView themeValue = dialog.findViewById(R.id.info_theme_value);
        LinearLayout choices = new LinearLayout(this);
        choices.setOrientation(LinearLayout.VERTICAL);
        // The Info page builder nests rows differently per layout: never assume the theme row's
        // grandparent is a LinearLayout (it crashed with a DecorView on the Flip inner screen).
        View themeRow = themeValue == null ? null : (themeValue.getParent() instanceof View
                ? (View) themeValue.getParent() : null);
        LinearLayout display = themeRow != null && themeRow.getParent() instanceof LinearLayout
                ? (LinearLayout) themeRow.getParent() : content;
        int themeRowAt = themeRow == null ? -1 : display.indexOfChild(themeRow);
        display.addView(choices, themeRowAt >= 0 ? themeRowAt + 1 : display.getChildCount());
        bindSettingsLists(choices);
    }

    private Map<String, String> infoModelLabels() {
        Map<String, String> labels = new LinkedHashMap<>();
        for (String pane : groupedModelPanes()) {
            labels.put(pane, modelLabel(pane, paneOf(snapshot, pane)));
        }
        return labels;
    }

    private String infoModelReadiness(String pane, JSONObject model) {
        boolean cableReady = !PaneKeys.pc(pane)
                || !Boolean.FALSE.equals(cableConnected) && !awaitingReplugSnapshot;
        return reachable && !offline && cableReady && model != null && model.optBoolean("ready")
                ? getString(R.string.ready_to_ask) : getString(R.string.model_not_ready);
    }

    private void updateInfoModelRows(Dialog dialog) {
        View content = dialog.findViewById(R.id.info_content);
        Object update = content == null ? null : content.getTag(R.id.info_content);
        if (update instanceof Runnable) ((Runnable) update).run();
    }

    private void rebuildInfo(Dialog dialog) {
        TextView oldError = dialog.findViewById(R.id.info_forget_error);
        CharSequence message = oldError == null ? "" : oldError.getText();
        populateInfo(dialog);
        TextView newError = dialog.findViewById(R.id.info_forget_error);
        if (newError != null) newError.setText(message);
        applyPaletteToDialog(dialog);
    }

    private void applyReaderPreference(Dialog dialog, int revealId) {
        View keyboardFocus = dialog.getCurrentFocus();
        int keyboardFocusId = keyboardFocus == null ? View.NO_ID : keyboardFocus.getId();
        View toggle = dialog.findViewById(R.id.reader_mode_toggle);
        int accessibilityFocusId = toggle != null && toggle.isAccessibilityFocused()
                ? toggle.getId() : View.NO_ID;
        for (UiSettings.ReaderFont font : UiSettings.ReaderFont.values()) {
            View option = dialog.findViewById(font.viewId);
            if (option != null && option.isAccessibilityFocused()) {
                accessibilityFocusId = font.viewId;
                break;
            }
        }
        readerTextStyle.restore();
        typography.useReader(uiSettings);
        if (!typography.readerEnabled()) clearNoteEditorError();
        updateReaderLabels();
        applyUi();
        applyComposerRowHeight(compactImeVisible);
        for (PaneViews pane : paneViews.values()) {
            if (pane.answer.getTag() instanceof AnswerRenderState) {
                AnswerRenderState rendered = (AnswerRenderState) pane.answer.getTag();
                pane.answer.setTag(null);
                setMarkdownText(pane.answer, rendered.raw, true, rendered.provisional);
            }
        }
        if (expandedBlocks != null) {
            expandedBlocks.applyTextStyle(view -> {
                typography.body(view, typography.bodySp());
                if (view.getTag() instanceof AnswerRenderState rendered) {
                    view.setTag(null);
                    setMarkdownText(view, rendered.raw, true, rendered.provisional, rendered.answerStart);
                }
            });
        }
        rebuildInfo(dialog);
        View keyboardTarget = dialog.findViewById(keyboardFocusId);
        if (keyboardTarget != null) keyboardTarget.requestFocus();
        View accessibilityTarget = dialog.findViewById(accessibilityFocusId);
        if (accessibilityTarget != null) {
            accessibilityTarget.post(() -> accessibilityTarget.performAccessibilityAction(
                    AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
        } else if (keyboardTarget == null) {
            View reveal = dialog.findViewById(revealId);
            if (reveal == null) return;
            reveal.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
                @Override public void onLayoutChange(View view, int left, int top, int right,
                        int bottom, int oldLeft, int oldTop, int oldRight, int oldBottom) {
                    view.removeOnLayoutChangeListener(this);
                    view.post(() -> view.requestRectangleOnScreen(
                            new Rect(0, 0, view.getWidth(), view.getHeight()), true));
                }
            });
        }
    }

    private void showFontLicenses() {
        StringBuilder licenses = new StringBuilder();
        for (int resource : new int[]{R.raw.ofl_source_serif_4, R.raw.ofl_inter,
                R.raw.ofl_newsreader, R.raw.ofl_jetbrains_mono, R.raw.ofl_noto_serif,
                R.raw.ofl_liberation_mono, R.raw.ofl_opendyslexic, R.raw.ofl_atkinson_hyperlegible}) {
            try (InputStream input = getResources().openRawResource(resource);
                    java.io.Reader reader = new java.io.InputStreamReader(input, StandardCharsets.UTF_8)) {
                char[] buffer = new char[4096];
                int count;
                while ((count = reader.read(buffer)) != -1) licenses.append(buffer, 0, count);
                licenses.append("\n\n");
            } catch (IOException failure) {
                licenses.setLength(0);
                licenses.append(getString(R.string.info_font_licenses_unavailable));
                break;
            }
        }
        showAlert(new AlertDialog.Builder(this, R.style.LinkDialogTheme)
                .setTitle(R.string.info_font_licenses)
                .setMessage(licenses.toString())
                .setPositiveButton(R.string.close, null));
    }

    private String appVersionName() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (android.content.pm.PackageManager.NameNotFoundException missing) {
            return getString(R.string.info_unavailable);
        }
    }

    private void scrollInfoToDisplay(Dialog dialog) {
        ScrollView scroll = dialog.findViewById(R.id.info_content).getParent() instanceof ScrollView
                ? (ScrollView) dialog.findViewById(R.id.info_content).getParent() : null;
        LinearLayout content = dialog.findViewById(R.id.info_content);
        if (scroll == null) return;
        for (int i = 0; i < content.getChildCount(); i++) {
            View child = content.getChildAt(i);
            if (child instanceof TextView && "Display".contentEquals(
                    ((TextView) child).getText())) {
                scroll.post(() -> scroll.smoothScrollTo(0, child.getTop()));
                return;
            }
        }
    }

    private String trustedPcLabel() {
        JSONObject gpu = snapshot == null ? null : snapshot.optJSONObject("gpu");
        JSONObject link = gpu == null ? null : gpu.optJSONObject("link");
        if (!reachable || link == null || link.optJSONObject("pc") == null) return null;
        String label = pcLabel(gpu);
        return label.isEmpty() ? pcWords(R.string.pc) : label;
    }

    private String trustedPcFingerprint() {
        JSONObject gpu = snapshot == null ? null : snapshot.optJSONObject("gpu");
        JSONObject link = gpu == null ? null : gpu.optJSONObject("link");
        return !reachable || link == null ? "" : pcFingerprint(link.optJSONObject("pc"));
    }

    private static String pcFingerprint(JSONObject pc) {
        if (pc == null) return "";
        String id = pc.optString("id", "");
        return PcFingerprint.normalized(id);
    }

    private boolean sameTrustedPc(String label, String fingerprint) {
        return ForgetAction.canConfirm(label, fingerprint,
                trustedPcLabel(), trustedPcFingerprint());
    }

    private void showForgetConfirmation(Dialog info) {
        // Capture the exact identifier visible in Settings. A later snapshot must not
        // replace the fingerprint attached to this confirmed request.
        String label = ((TextView) info.findViewById(R.id.info_pc)).getText().toString();
        String fingerprint = PcFingerprint.normalized(
                ((TextView) info.findViewById(R.id.info_pc_id)).getText().toString());
        if (label.isEmpty() || isBusy() || !info.isShowing()) return;
        setIfChanged(info.findViewById(R.id.info_forget_error), "");
        boolean mac = "MacBook".equals(ComputerWords.apply("PC"));
        filterObscuredPositive(showAlert(new AlertDialog.Builder(this, R.style.LinkDialogTheme)
                .setTitle(mac ? R.string.forget_saved_mac_title : R.string.forget_saved_pairing_title)
                .setMessage(getString(R.string.forget_pairing_message, label))
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(mac ? R.string.forget_saved_mac : R.string.forget_saved_pairing,
                        (ignored, which) -> {
                    if (isBusy()) return;
                    if (!sameTrustedPc(label, fingerprint)) {
                        setIfChanged(info.findViewById(R.id.info_forget_error),
                                pcWords(R.string.forget_pc_changed));
                        return;
                    }
                    postForget(info, fingerprint);
                })));
    }

    /** The positive button is what authorizes Forget, so it ignores taps through overlays. */
    private static AlertDialog filterObscuredPositive(AlertDialog dialog) {
        Button positive = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        if (positive != null) positive.setFilterTouchesWhenObscured(true);
        return dialog;
    }

    private void postForget(Dialog info, String shownPcId) {
        if (!visible || !reachable || isBusy() || !info.isShowing()) return;
        if (ForgetAction.body(shownPcId, null) == null) {
            setIfChanged(info.findViewById(R.id.info_forget_error),
                    pcWords(R.string.forget_pc_changed));
            styleInfoError(info);
            return;
        }
        JSONObject latest = snapshot;
        acting = true;
        handler.removeCallbacks(poll);
        pairingFailure.clear();
        setIfChanged(error, "");
        info.findViewById(R.id.info_forget_pc).setEnabled(false);
        setIfChanged(info.findViewById(R.id.info_forget_error), "");
        styleInfoError(info);
        updateButtons();
        network.execute(() -> {
            try {
                JSONObject updated = postControl("forget", shownPcId,
                        proof -> new JSONObject(ForgetAction.body(shownPcId, proof)), latest);
                handler.post(() -> {
                    acting = false;
                    if (!visible) return;
                    reachable = true;
                    showSnapshot(updated);
                    schedule(0);
                });
            } catch (IOException | JSONException failure) {
                handler.post(() -> {
                    acting = false;
                    if (!visible) return;
                    String message = failure instanceof ControlKeyMissing
                            ? keyMissingMessage((ControlKeyMissing) failure)
                            : failure instanceof AiClient.ApiException
                            ? failure.getMessage() : getString(R.string.action_failed);
                    if (info.isShowing()) {
                        setIfChanged(info.findViewById(R.id.info_forget_error), message);
                        styleInfoError(info);
                        JSONObject gpu = snapshot == null ? null : snapshot.optJSONObject("gpu");
                        updateInfoPcRows(info, gpu, pcConnection(gpu));
                    } else setIfChanged(error, message);
                    updateButtons();
                    schedule(2000);
                });
            }
        });
    }

    private static String pcLabel(JSONObject gpu) {
        if (gpu == null) return "";
        JSONObject link = gpu.optJSONObject("link");
        JSONObject pc = link == null ? null : link.optJSONObject("pc");
        String label = computerLabel(pc);
        if (!label.isEmpty()) return label;
        JSONObject pending = link == null ? null : link.optJSONObject("pending");
        label = computerLabel(pending);
        if (!label.isEmpty()) return label;
        label = gpu.optString("where").trim();
        return "unknown".equalsIgnoreCase(label) ? "" : label;
    }

    /**
     * Debug builds only: {@code --es design_option <id>} picks a redesign look and
     * {@code --es design_cable in|out} pins the cable state for host screenshots.
     */
    private void loadUiStrings() {
        UiStrings.tabAsk = getString(R.string.tab_ask);
        UiStrings.tabNotes = getString(R.string.reader_notes_label);
        UiStrings.tabInfo = getString(R.string.info_title);
        UiStrings.answering = getString(R.string.lane_answering);
        UiStrings.whereComputer = getString(R.string.where_computer);
        UiStrings.wherePhone = getString(R.string.where_phone);
        UiStrings.secondsFormat = getString(R.string.elapsed_seconds_format);
        UiStrings.editionFormat = getString(R.string.reader_edition);
        UiStrings.ledgerDone = getString(R.string.ledger_state_done);
        UiStrings.ledgerWorking = getString(R.string.ledger_state_working);
        UiStrings.ledgerWarming = getString(R.string.ledger_state_warming);
        UiStrings.ledgerQueued = getString(R.string.ledger_state_queued);
        UiStrings.ledgerPaused = getString(R.string.ledger_state_paused);
        UiStrings.ledgerStopped = getString(R.string.ledger_state_stopped);
        UiStrings.ledgerFailed = getString(R.string.ledger_state_failed);
        UiStrings.accessibilitySecondsFormat = getString(
                R.string.ledger_accessibility_seconds_format);
        UiStrings.accessibilityWordFormat = getString(R.string.ledger_accessibility_word_format);
        UiStrings.accessibilityWordsFormat = getString(R.string.ledger_accessibility_words_format);
        UiStrings.notMeasured = getString(R.string.ledger_not_measured);
    }

    private void loadDesignPreview(Intent intent) {
        if ((getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) == 0) {
            DesignTokens.active = null;
            designCable = null;
            return;
        }
        SharedPreferences prefs = getSharedPreferences("design_preview", MODE_PRIVATE);
        SharedPreferences.Editor edit = prefs.edit();
        for (String key : new String[]{"design_option", "design_cable"}) {
            if (intent != null && intent.hasExtra(key)) edit.putString(key, intent.getStringExtra(key));
        }
        edit.commit();
        // Demo build: the Ledger look (option c) is the default; --es design_option <id> still overrides it.
        DesignTokens.active = DesignTokens.forId(prefs.getString("design_option", "c"));
        String cable = prefs.getString("design_cable", "");
        designCable = "in".equals(cable) ? Boolean.TRUE : "out".equals(cable) ? Boolean.FALSE : null;
    }

    private static volatile Boolean designCable;

    static Boolean designCable() {
        return designCable;
    }

    private int themeColor(int resId) {
        if (resId == R.color.newspaper_paper) return parseHex(palette.paper());
        if (resId == R.color.newspaper_ink) return parseHex(palette.ink());
        if (resId == R.color.newspaper_stroke) return parseHex(palette.stroke());
        if (resId == R.color.you_asked_label) return parseHex(palette.label());
        if (resId == R.color.newspaper_error) return parseHex(palette.error());
        if (resId == R.color.newspaper_ok) return parseHex(palette.ok());
        return getColor(resId);
    }

    /** The ask dock sits one tonal step above the page in a redesign look. */
    private int dockColor() {
        return parseHex(palette.raised());
    }

    /** The ask dock: one tonal step up with a hairline along its top edge in a redesign look. */
    private android.graphics.drawable.Drawable dockBackground() {
        DesignTokens look = DesignTokens.active;
        if (look == null) return new android.graphics.drawable.ColorDrawable(dockColor());
        android.graphics.drawable.LayerDrawable layers = new android.graphics.drawable.LayerDrawable(
                new android.graphics.drawable.Drawable[]{
                        new android.graphics.drawable.ColorDrawable(parseHex(look.hairline)),
                        new android.graphics.drawable.ColorDrawable(dockColor())});
        layers.setLayerInset(1, 0, Math.max(1, Math.round(getResources().getDisplayMetrics().density)), 0, 0);
        return layers;
    }

    private static int parseHex(String hex) {
        return UiPalette.argb(hex);
    }

    private boolean systemDark() {
        int night = getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return night != Configuration.UI_MODE_NIGHT_NO;
    }

    private int readerCopy(int standard, int reader) {
        return typography.readerEnabled() ? reader : standard;
    }

    private String editionLabel() {
        LocalDate date = LocalDate.now();
        datelineClock.drawn(date);
        return editionLabel(date);
    }

    private String editionLabel(LocalDate date) {
        return typography.readerEnabled()
                ? getString(R.string.reader_edition, Dateline.dateLabel(date), ComputerWords.PC)
                : Dateline.format(date, ComputerWords.PC);
    }

    private void updateDeviceKickers() {
        if (devicePhoneKicker != null) devicePhoneKicker.setText(readerCopy(
                R.string.device_phone_kicker, R.string.reader_phone_label));
        if (deviceComputerKicker != null) deviceComputerKicker.setText(readerCopy(
                R.string.device_computer_kicker, R.string.reader_computer_label));
    }

    private String paneKicker(String pane, String computer) {
        if (FormFactorLayoutPolicy.flipLedgerInner(panel)) {
            boolean pc = PaneKeys.pc(pane);
            String heading = getString(pc ? R.string.device_computer_kicker
                    : R.string.device_phone_kicker);
            TextView name = pc ? deviceComputerName : devicePhoneName;
            String liveName = name == null ? "" : name.getText().toString().trim();
            return liveName.isEmpty() || liveName.equalsIgnoreCase(heading)
                    ? heading : heading + " · " + liveName;
        }
        return !PaneKeys.pc(pane) && typography.readerEnabled()
                ? getString(R.string.reader_phone_label) : PaneKeys.kicker(pane, computer);
    }

    private void updateReaderLabels() {
        for (PaneViews pane : paneViews.values()) {
            if (!PaneKeys.pc(pane.pane)) {
                setIfChanged(pane.kicker, paneKicker(pane.pane, ComputerWords.current()));
            }
        }
        if (dateline != null) pcLabelled(dateline, editionLabel());
        if (frontDateline != null) pcLabelled(frontDateline, editionLabel());
        updateDeviceKickers();
        updateNotesTab();
        refreshTimelineLabels();
    }

    /** Re-sets the edition line only when the calendar day has changed since it was drawn. */
    private void refreshEditionDate() {
        LocalDate date = LocalDate.now();
        if (!datelineClock.stale(date)) return;
        datelineClock.redrawn(date);
        if (dateline != null) pcLabelled(dateline, editionLabel(date));
        if (frontDateline != null) pcLabelled(frontDateline, editionLabel(date));
    }

    private void refreshTimelineLabels() {
        if (notebookTimelineTicks == null || notebookTimeline == null
                || !(notebookTimeline.getTag() instanceof List)) return;
        @SuppressWarnings("unchecked")
        List<NotebookTimeline.Tick> ticks = (List<NotebookTimeline.Tick>) notebookTimeline.getTag();
        for (int i = 0; i < ticks.size() && i < notebookTimelineTicks.getChildCount(); i++) {
            TextView tick = (TextView) notebookTimelineTicks.getChildAt(i);
            String label = timelineLabel(ticks.get(i));
            tick.setText(label);
            tick.setContentDescription(getString(R.string.notes_timeline_jump, ticks.get(i).label));
        }
        applyCoverNotesTimeline();
    }

    private String timelineLabel(NotebookTimeline.Tick tick) {
        return typography.readerEnabled() ? tick.readerLabel : tick.label;
    }

    private void applyUi() {
        typography.useReader(uiSettings);
        typography.useChoice(uiSettings.typography());
        typography.useCover(coverMode);
        palette = uiSettings.palette(systemDark());
        applyPaletteToPage();
        applyTypographyToPage();
        applyErrorView();
        if (frontThumbBar != null) {
            frontThumbBar.updatePalette(palette);
            frontThumbBar.updateFontScale(getResources().getConfiguration().fontScale);
        }
        if (busSpine != null) refreshBusSpine();
        if (frontDateline != null) frontDateline.setTextColor(themeColor(R.color.newspaper_ink));
        if (frontScoreboard != null) {
            refreshScoreboardCompact();
            frontScoreboard.updatePalette(themeColor(R.color.newspaper_ink),
                    themeColor(R.color.newspaper_ok), themeColor(R.color.newspaper_error));
            updateFrontPageScoreboard(timingLanes == null
                    ? Collections.emptyList() : timingLanes);
        }
        refreshFrontPageMasthead();
        if (typography.readerEnabled()) readerTextStyle.apply(getWindow().getDecorView());
        showHeat(heatStatus); // the meter's heat color follows the new theme
        JSONObject gpu = snapshot == null ? null : snapshot.optJSONObject("gpu");
        renderLinkBanner(pcConnection(gpu) == Connection.CONNECTED, hasVisiblePcWork());
    }

    private void applySystemBars(Window window) {
        if (window == null) return;
        int paper = themeColor(R.color.newspaper_paper);
        window.setStatusBarColor(paper);
        window.setNavigationBarColor(paper);
        if (Build.VERSION.SDK_INT >= 30) {
            android.view.WindowInsetsController controller = window.getInsetsController();
            if (controller != null) {
                int light = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                controller.setSystemBarsAppearance(palette.darkSystemBarIcons() ? light : 0, light);
            }
        } else {
            View decor = window.getDecorView();
            int flags = decor.getSystemUiVisibility();
            int lightFlags = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            if (Build.VERSION.SDK_INT >= 26) {
                lightFlags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            }
            decor.setSystemUiVisibility(palette.darkSystemBarIcons()
                    ? flags | lightFlags : flags & ~lightFlags);
        }
    }

    private GradientDrawable panelDrawable(String strokeHex) {
        return panelDrawable(strokeHex, cardStrokePx());
    }

    private GradientDrawable panelDrawable(String strokeHex, int strokeWidthPx) {
        GradientDrawable drawable = new GradientDrawable();
        DesignTokens look = DesignTokens.active;
        drawable.setColor(look != null ? parseHex(look.surface) : themeColor(R.color.newspaper_paper));
        drawable.setStroke(Math.max(1, strokeWidthPx), parseHex(look != null
                && strokeHex.equals(palette.stroke()) ? look.hairline : strokeHex));
        if (look != null) drawable.setCornerRadius(look.radiusDp * getResources().getDisplayMetrics().density);
        return drawable;
    }

    private int cardStrokePx() {
        float width = LaneCardLayout.STROKE_DP * getResources().getDisplayMetrics().density;
        return Math.max(1, Math.round(width));
    }

    private View horizontalRule() {
        View rule = new View(this);
        rule.setBackgroundColor(themeColor(R.color.newspaper_stroke));
        return rule;
    }

    private LinearLayout.LayoutParams ruleLayoutParams() {
        return new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, cardStrokePx());
    }

    private void applyCardStroke(View card, UiPalette.Tone tone) {
        if (card != null) card.setBackground(panelDrawable(palette.cardStroke(tone)));
    }

    private void applyLaneFrameStroke(View card, CharSequence state) {
        applyLaneFrameStroke(card, state, false);
    }

    private void applyLaneFrameStroke(View card, CharSequence state, boolean cablePaused) {
        LaneStrokeDrawable priorDrawable = card.getBackground() instanceof LaneStrokeDrawable
                ? (LaneStrokeDrawable) card.getBackground() : null;
        LaneFrameStroke stroke = LaneFrameStroke.fromText(state, cablePaused,
                reduceMotionEnabled || !ValueAnimator.areAnimatorsEnabled(),
                SystemClock.elapsedRealtime());
        if (stroke.kind != LaneFrameStroke.Kind.ACTIVE) {
            ValueAnimator previous = laneStrokeAnimations.remove(card);
            if (previous != null) previous.cancel();
            priorDrawable = null;
        }
        float width = stroke.widthDp * getResources().getDisplayMetrics().density;
        LaneStrokeDrawable drawable = priorDrawable;
        if (drawable == null) {
            drawable = new LaneStrokeDrawable(parseHex(palette.ok()),
                    parseHex(palette.error()), width, stroke.kind,
                    stroke.alpha, stroke.paused,
                    getResources().getDisplayMetrics().scaledDensity, typography);
            card.setBackground(drawable);
        }
        final LaneStrokeDrawable activeDrawable = drawable;
        activeDrawable.setState(stroke.paused, stroke.alpha, stroke.kind, width);
        ValueAnimator running = laneStrokeAnimations.get(card);
        if (!stroke.animate && running != null) {
            running.cancel();
            laneStrokeAnimations.remove(card);
        }
        if (stroke.kind == LaneFrameStroke.Kind.ACTIVE && !stroke.paused && stroke.animate
                && card.isShown() && card.isAttachedToWindow()
                && !laneStrokeAnimations.containsKey(card)) {
            ValueAnimator animator = ValueAnimator.ofFloat(0f, 1f);
            animator.setDuration(LaneFrameStroke.BREATH_PERIOD_MS / 2L);
            animator.setRepeatCount(ValueAnimator.INFINITE);
            animator.setRepeatMode(ValueAnimator.REVERSE);
            animator.setInterpolator(new android.view.animation.AccelerateDecelerateInterpolator());
            animator.addUpdateListener(value -> {
                int alpha = FrameStatePolicy.ANSWERING_MAX_ALPHA - Math.round(
                        (FrameStatePolicy.ANSWERING_MAX_ALPHA - FrameStatePolicy.ANSWERING_MIN_ALPHA)
                                * (float) value.getAnimatedValue());
                activeDrawable.setAlphaValue(alpha);
                card.invalidate((int) activeDrawable.bounds.left, (int) activeDrawable.bounds.top,
                        (int) activeDrawable.bounds.right, (int) activeDrawable.bounds.bottom);
            });
            laneStrokeAnimations.put(card, animator);
            animator.start();
        }
        card.setContentDescription(strokeContentDescription(state, stroke.paused));
        for (PaneViews pane : paneViews.values()) {
            if (pane.card != card) continue;
            boolean done = stroke.kind == LaneFrameStroke.Kind.DONE;
            boolean onGreen = done && DesignTokens.active == null;
            pane.heading.setTextColor(onGreen ? Color.WHITE : themeColor(R.color.newspaper_ink));
            pane.byline.setTextColor(onGreen ? Color.WHITE : DesignTokens.active != null
                    ? themeColor(R.color.you_asked_label) : themeColor(R.color.newspaper_ink));
            pane.answer.setTextColor(onGreen ? Color.WHITE : themeColor(R.color.newspaper_ink));
            break;
        }
    }

    private String strokeContentDescription(CharSequence state, boolean paused) {
        LaneFrameStroke stroke = LaneFrameStroke.fromText(state);
        String label = paused ? "paused" : stroke.kind == LaneFrameStroke.Kind.ACTIVE ? "answering"
                : stroke.kind == LaneFrameStroke.Kind.DONE ? "done"
                : stroke.kind == LaneFrameStroke.Kind.ERROR ? "error"
                : stroke.kind == LaneFrameStroke.Kind.STOPPED ? "stopped" : "queued";
        if (WorkingIndicator.preparing(state)) label = state.toString();
        return cardModelName(state) + ", " + label;
    }

    private String strokeContentDescription(CharSequence state) {
        return strokeContentDescription(state, false);
    }

    private String cardModelName(CharSequence state) {
        for (PaneViews article : paneViews.values()) {
            if (article.state.getText() == state || article.state.getText().toString().contentEquals(state)) {
                return article.heading.getText().toString();
            }
        }
        return getString(R.string.app_name);
    }

    private void detachLaneFrame(View card) {
        ValueAnimator animator = laneStrokeAnimations.remove(card);
        if (animator != null) animator.cancel();
    }

    private static final class LaneStrokeDrawable extends android.graphics.drawable.Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF bounds = new RectF();
        private final int green, red;
        private float width;
        private final float markTextSize;
        private final float density;
        private final android.graphics.DashPathEffect pausedDash =
                new android.graphics.DashPathEffect(new float[] {6f, 4f}, 0f);
        private LaneFrameStroke.Kind kind;
        private boolean paused;
        private int alpha;
        private final Typography typography;

        LaneStrokeDrawable(int green, int red, float width, LaneFrameStroke.Kind kind,
                           int alpha, boolean paused,
                           float scaledDensity, Typography typography) {
            this.typography = typography;
            density = scaledDensity;
            this.green = green; this.red = red; this.width = width;
            this.kind = kind;
            markTextSize = 12f * scaledDensity;
            this.alpha = alpha; this.paused = paused;
        }

        void setAlphaValue(int value) { alpha = value; invalidateSelf(); }
        void setState(boolean isPaused, int opacity, LaneFrameStroke.Kind newKind, float strokeWidth) {
            width = strokeWidth;
            paused = isPaused;
            alpha = opacity;
            kind = newKind;
            invalidateSelf();
        }

        @Override public void draw(Canvas canvas) {
            android.graphics.Rect rect = getBounds();
            bounds.set(width / 2f, width / 2f, rect.width() - width / 2f,
                    rect.height() - width / 2f);
            DesignTokens look = DesignTokens.active;
            if (look != null) {
                drawDesigned(canvas, look);
                return;
            }
            if (kind == LaneFrameStroke.Kind.DONE) {
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(FrameStateDrawable.DONE_FILL);
                canvas.drawRect(bounds, paint);
            }
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(width);
            paint.setPathEffect(paused ? pausedDash : null);
            int base = kind == LaneFrameStroke.Kind.DONE ? green
                    : kind == LaneFrameStroke.Kind.ERROR ? red
                    : kind == LaneFrameStroke.Kind.STOPPED ? Color.DKGRAY : Color.WHITE;
            paint.setColor(base);
            paint.setAlpha(alpha);
            canvas.drawRect(bounds, paint);
            paint.setAlpha(255);
            if (kind == LaneFrameStroke.Kind.DONE || kind == LaneFrameStroke.Kind.ERROR) {
                drawCornerMark(canvas, kind);
                return;
            }
            if (paused) {
                paint.setColor(Color.WHITE);
                drawPausedMark(canvas);
                return;
            }
            paint.setPathEffect(null);
        }

        private void drawDesigned(Canvas canvas, DesignTokens look) {
            float radius = look.radiusDp * density;
            paint.setPathEffect(null);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(UiPalette.argb(look.surface));
            canvas.drawRoundRect(bounds, radius, radius, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.min(width, density * 1.5f));
            paint.setPathEffect(paused ? pausedDash : null);
            int edge = kind == LaneFrameStroke.Kind.ERROR ? red
                    : kind == LaneFrameStroke.Kind.ACTIVE ? UiPalette.argb(look.ink)
                    : UiPalette.argb(look.hairline);
            paint.setColor(edge);
            paint.setAlpha(kind == LaneFrameStroke.Kind.ACTIVE ? alpha : 255);
            canvas.drawRoundRect(bounds, radius, radius, paint);
            paint.setAlpha(255);
            paint.setPathEffect(null);
            if (kind == LaneFrameStroke.Kind.DONE || kind == LaneFrameStroke.Kind.ERROR || paused) {
                String mark = paused ? "‖" : kind == LaneFrameStroke.Kind.DONE ? "✓" : "✕";
                int disc = kind == LaneFrameStroke.Kind.DONE ? green
                        : kind == LaneFrameStroke.Kind.ERROR ? red : UiPalette.argb(look.ink);
                float size = Math.max(width * LaneFrameStroke.MARK_SIZE_STROKE_RATIO,
                        markTextSize * LaneFrameStroke.MARK_SIZE_TEXT_RATIO) * 1.25f;
                float inset = Math.max(radius / 2f, 8f * density);
                float left = bounds.right - inset - size;
                float top = bounds.top + inset;
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(disc);
                canvas.drawCircle(left + size / 2f, top + size / 2f, size / 2f, paint);
                paint.setColor(UiPalette.argb(look.surface));
                paint.setStyle(Paint.Style.STROKE);
                FrameStateDrawable.drawMark(canvas, paint, mark, left + size * 0.1f, top + size * 0.1f,
                        size * 0.8f);
            }
        }

        private void drawCornerMark(Canvas canvas, LaneFrameStroke.Kind kind) {
            drawMark(canvas, kind == LaneFrameStroke.Kind.DONE ? "✓" : "✕");
        }

        private void drawPausedMark(Canvas canvas) {
            drawMark(canvas, "‖");
        }

        private void drawMark(Canvas canvas, String mark) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.WHITE);
            float size = Math.max(width * LaneFrameStroke.MARK_SIZE_STROKE_RATIO,
                    markTextSize * LaneFrameStroke.MARK_SIZE_TEXT_RATIO);
            float inset = Math.max(width / 2f, size * 0.1f);
            float right = bounds.right + width / 2f - inset;
            float top = bounds.top + width / 2f;
            if (typography.readerEnabled()) {
                FrameStateDrawable.drawMark(canvas, paint, mark, right - size, top, size);
            } else {
                paint.setTextSize(size);
                paint.setTypeface(Typeface.DEFAULT_BOLD);
                paint.setTextAlign(Paint.Align.RIGHT);
                canvas.drawText(mark, right, top + size * 0.82f, paint);
                paint.setTextAlign(Paint.Align.LEFT);
            }
        }

        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); invalidateSelf(); }
        @Override public void setColorFilter(android.graphics.ColorFilter filter) {
            paint.setColorFilter(filter); invalidateSelf();
        }
        @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
    }

    private void applyTone(TextView view) {
        if (view != null) PausedChip.apply(view, palette, dp(Space.S));
    }

    private void applyErrorView() {
        if (error == null) return;
        syncErrorVisibility();
        boolean has = error.getText() != null && error.getText().length() > 0;
        error.setTextColor(parseHex(has ? palette.error() : palette.ink()));
    }

    private void styleInfoError(Dialog dialog) {
        TextView line = dialog.findViewById(R.id.info_forget_error);
        if (line == null) return;
        boolean hasError = line.getText() != null && line.getText().length() > 0;
        line.setTextColor(parseHex(hasError ? palette.error() : palette.ink()));
    }

    private void styleErrorButton(Button button, boolean errorState) {
        if (button == null) return;
        styleButton(button, parseHex(errorState ? palette.error() : palette.ink()),
                panelDrawable(errorState ? palette.error() : palette.stroke()));
    }

    private void styleLaneRetry(Button button, LaneHealth.Verdict verdict) {
        UiPalette.Tone tone = UiPalette.toneFromStatus(
                verdict.status == null ? "" : verdict.status.name(), verdict.garbled);
        styleErrorButton(button, UiPalette.retryAppliesToError(tone));
    }

    private void applyPaletteToPage() {
        applySystemBars(getWindow());
        int paper = themeColor(R.color.newspaper_paper);
        int ink = themeColor(R.color.newspaper_ink);
        int label = themeColor(R.color.you_asked_label);
        View root = findViewById(R.id.root);
        if (root != null) root.setBackgroundColor(paper);
        if (screen != null) screen.setBackgroundColor(paper);
        recolorChrome(screen, paper, ink, label);
        if (pairingClosed != null) pairingClosed.setBackground(panelDrawable(palette.stroke()));
        if (pairing != null) {
            pairing.setBackgroundColor(paper);
            recolorChrome(pairing, paper, ink, label);
            applyPairingCountdownTone();
        }
        if (notes != null) {
            notes.setTextColor(ink);
            notes.setHintTextColor(label);
            if (notesPageEditor) notes.setBackground(panelDrawable(palette.stroke()));
            else notes.setBackgroundColor(paper);
            notes.setRuleColor(themeColor(R.color.newspaper_stroke));
        }
        if (notebookRail != null) notebookRail.updatePalette(palette);
        if (notesPageRoot != null) {
            notesPageRoot.setBackgroundColor(paper);
            recolorChrome(notesPageRoot, paper, ink, label);
            for (View row : noteRows.values()) {
                if (row.getParent() instanceof View) {
                    ((View) row.getParent()).setBackground(panelDrawable(palette.stroke()));
                }
            }
            if (noteSaveAction != null) stylePrimaryButton(noteSaveAction);
            if (rewritePanel != null) {
                rewritePanel.setBackground(panelDrawable(palette.stroke()));
                Button accept = rewritePanel.findViewById(R.id.notes_rewrite_accept);
                if (accept != null) stylePrimaryButton(accept);
            }
        }
        if (notesDetail != null) notesDetail.setBackground(panelDrawable(palette.stroke()));
        if (noteTitleInput != null) {
            noteTitleInput.setBackground(panelDrawable(palette.stroke()));
            noteTitleInput.setHintTextColor(label);
        }
        if (notesCard != null && !notesDragActive) {
            notesCard.setBackground(panelDrawable(palette.stroke()));
        }
        styleDeviceBand();
        styleNotesDock();
        syncErrorVisibility();
        if (noSelectionCard != null) {
            noSelectionCard.setBackground(panelDrawable(palette.stroke()));
            recolorChrome(noSelectionCard, paper, ink, label);
        }
        if (bottomDock != null) {
            recolorChrome(bottomDock,
                    themeColor(R.color.newspaper_paper),
                    themeColor(R.color.newspaper_ink),
                    themeColor(R.color.you_asked_label));
        }
        for (PaneViews pane : paneViews.values()) {
            applyLaneFrameStroke(pane.card, pane.state.getText(),
                    UiPalette.tone(pane.state.getText()) == UiPalette.Tone.PAUSED);
            applyTone(pane.state);
            applyTone(pane.kicker);
        }
        applyTone(status);
        applyErrorView();
        styleErrorButton(retry, retry != null && retry.getVisibility() == View.VISIBLE);
        if (send != null) styleComposerAction(send, true);
        if (stop != null && DesignTokens.active != null) styleComposerAction(stop, false);
        if (prompt != null) {
            prompt.setBackground(panelDrawable(palette.stroke()));
            prompt.setHintTextColor(themeColor(R.color.you_asked_label));
            prompt.setTextColor(themeColor(R.color.newspaper_ink));
        }
        LinearLayout composer = composerView();
        LinearLayout row = findViewById(R.id.input_row);
        if (composer != null) composer.setBackground(dockBackground());
        if (row != null) row.setBackgroundColor(dockColor());
        if (info != null) styleChromeOutline(info);
        if (settings != null) styleChromeOutline(settings);
        if (settingsDialog != null && settingsDialog.isShowing()) applyPaletteToDialog(settingsDialog);
        if (infoDialog != null && infoDialog.isShowing()) applyPaletteToDialog(infoDialog);
        if (articleDialog != null && articleDialog.isShowing()) applyPaletteToDialog(articleDialog);
        if (historyDialog != null && historyDialog.isShowing()) {
            applyPaletteToDialog(historyDialog);
            renderHistoryTopicChips();
        }
        renderNotebookTopicChips(TopicEntries.notebookScope(activeNotebookId));
    }

    private void stylePrimaryButton(Button button) {
        GradientDrawable fill = new GradientDrawable();
        fill.setColor(themeColor(R.color.newspaper_ink));
        DesignTokens look = DesignTokens.active;
        if (look != null) {
            fill.setCornerRadius(look.radiusDp * getResources().getDisplayMetrics().density);
        }
        styleButton(button, themeColor(R.color.newspaper_paper), fill);
    }

    private void styleComposerAction(Button button, boolean primary) {
        if (primary) stylePrimaryButton(button);
        else styleChromeOutline(button);
        if (DesignTokens.active != null) FlatButtonStyle.apply(button);
    }

    private void styleChromeOutline(Button button) {
        styleButton(button, themeColor(R.color.newspaper_ink), panelDrawable(palette.stroke()));
    }

    private void styleButton(Button button, int enabledText, GradientDrawable enabledBackground) {
        int[] disabled = {-android.R.attr.state_enabled};
        int[] enabled = {android.R.attr.state_enabled};
        button.setTextColor(new ColorStateList(new int[][]{disabled, enabled},
                new int[]{parseHex(palette.label()), enabledText}));
        GradientDrawable disabledBackground = panelDrawable(palette.stroke());
        disabledBackground.setAlpha(120);
        StateListDrawable backgrounds = new StateListDrawable();
        backgrounds.addState(disabled, disabledBackground);
        backgrounds.addState(enabled, enabledBackground);
        button.setBackground(backgrounds);
    }

    private void recolorChrome(View view, int paper, int ink, int label) {
        if (view == null) return;
        if (view == send || view == reconnect || view == allow || view == reopen) {
            stylePrimaryButton((Button) view);
            return;
        }
        if (view instanceof InfoDisplayLayoutRow.RadioRow) {
            InfoDisplayLayoutRow.tint((InfoDisplayLayoutRow.RadioRow) view, ink, paper,
                    themeColor(R.color.newspaper_stroke));
            return;
        }
        if (view.getId() == R.id.info_reader_switch_row || view.getId() == R.id.info_credits_card) {
            view.setBackground(InfoPageBuilder.outline(paper, themeColor(R.color.newspaper_stroke), cardStrokePx()));
        }
        if (view.getId() == R.id.info_credits_rule) {
            view.setBackgroundColor(themeColor(R.color.newspaper_stroke));
            return;
        }
        if (view instanceof Button) {
            Button button = (Button) view;
            // The scoreboard's row targets are transparent tap areas over rows it draws itself;
            // an outline fill would paint over those rows (blank ledger after a font or theme change).
            if (button.getParent() instanceof ScoreboardView) return;
            if (notebookTabRow != null && button.getParent() == notebookTabRow && button.isSelected()) {
                stylePrimaryButton(button);
                return;
            }
            if (button instanceof android.widget.Switch) {
                InfoPageBuilder.tintSwitch((android.widget.Switch) button, ink, label);
                return;
            }
            if (button == retry) {
                styleErrorButton(retry, retry.getVisibility() == View.VISIBLE);
                return;
            }
            styleChromeOutline(button);
            return;
        }
        if (view instanceof EditText) {
            EditText edit = (EditText) view;
            if (view != notes) {
                edit.setTextColor(ink);
                edit.setHintTextColor(label);
            }
            return;
        }
        if (view == notesTabLabel) {
            notesTabLabel.setTextColor(notesConfirming
                    ? parseHex(palette.ok())
                    : themeColor(R.color.you_asked_label));
            return;
        }
        if (view instanceof TextView
                && view != status && view != error
                && view != pairingCountdown
                && view.getTag(R.id.keeps_color) == null
                && (paneViews == null || !isPaneStateOrKicker(view))) {
            ((TextView) view).setTextColor(view.getId() == R.id.info_reader_description
                    || view.getId() == R.id.info_credits_detail ? label : ink);
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                recolorChrome(group.getChildAt(i), paper, ink, label);
            }
        }
    }

    private static void keepColor(TextView view) {
        view.setTag(R.id.keeps_color, Boolean.TRUE);
    }

    private boolean isPaneStateOrKicker(View view) {
        for (PaneViews pane : paneViews.values()) {
            if (view == pane.state || view == pane.kicker) return true;
        }
        return false;
    }

    private void applyPaletteToDialog(Dialog dialog) {
        if (dialog == null || dialog.getWindow() == null) return;
        Window window = dialog.getWindow();
        fitDialogToPane(window);
        readerTextStyle.watch(window.getDecorView());
        int paper = themeColor(R.color.newspaper_paper);
        int ink = themeColor(R.color.newspaper_ink);
        window.setBackgroundDrawable(new ColorDrawable(paper));
        applySystemBars(window);
        View content = window.findViewById(android.R.id.content);
        if (content instanceof ViewGroup && ((ViewGroup) content).getChildCount() > 0) {
            ((ViewGroup) content).getChildAt(0).setBackgroundColor(paper);
        }
        View infoPage = dialog.findViewById(R.id.info_page);
        if (infoPage != null) infoPage.setBackgroundColor(paper);
        if (dialog == settingsDialog && settingsPage != null) settingsPage.setBackgroundColor(paper);
        View infoRule = dialog.findViewById(R.id.info_rule);
        if (infoRule != null) infoRule.setBackgroundColor(themeColor(R.color.newspaper_stroke));
        recolorChrome(window.getDecorView(), paper, ink,
                themeColor(R.color.you_asked_label));
        if (dialog == infoDialog) {
            setInfoPcStatus(dialog, infoPcConnection);
            applyTone(dialog.findViewById(R.id.info_pairing));
            applyTone(dialog.findViewById(R.id.info_pairing_controls));
            styleInfoError(dialog);
        }
    }

    private void applyTypographyToPage() {
        typography.useChoice(uiSettings.typography());
        typography.useCover(coverMode);
        if (smallMasthead != null) typography.display(smallMasthead, COLLAPSED_MASTHEAD_SP);
        if (dateline != null) typography.dateline(dateline);
        typography.state(status);
        if (compactLaneStatus != null) typography.state(compactLaneStatus);
        if (coverMore != null) typography.byline(coverMore);
        typography.body(prompt, typography.bodySp());
        typography.body(send, typography.bodySp());
        typography.body(stop, typography.bodySp());
        typography.body(reconnect, typography.bodySp());
        typography.body(resetAskCopy, typography.bodySp());
        typography.body(resetAsk, typography.bodySp());
        typography.body(info, typography.bodySp());
        typography.body(settings, typography.bodySp());
        typography.body(error, typography.bodySp());
        typography.state(composerNotice);
        composerNotice.setTextColor(parseHex(palette.error()));
        typography.retry(retry);
        for (Button laneRetry : laneRetryButtons.values()) typography.retry(laneRetry);
        View questionLabel = findViewById(R.id.question_label);
        if (questionLabel instanceof TextView) typography.kicker((TextView) questionLabel);
        applyPairingTypography();
        if (deviceBand != null) {
            typography.kicker(devicePhoneKicker);
            typography.kicker(deviceComputerKicker);
            typography.headline(devicePhoneName, typography.headingSp());
            typography.headline(deviceComputerName, typography.headingSp());
            typography.state(deviceLink);
            deviceLink.setFontFeatureSettings(null);
        }
        if (bigMasthead != null) {
            typography.display(bigMasthead, coverMode
                    ? CoverScreenPolicy.MASTHEAD_SP : MASTHEAD_DISPLAY_SP);
        }
        if (question != null) {
            if (question.getText() instanceof Spanned) {
                question.setText(styleQuestionHeadline(question.getText().toString(),
                        getString(R.string.you_asked, "")));
            }
            configureQuestionHeadline(question);
        }
        if (notesTabLabel != null) typography.kicker(notesTabLabel);
        if (cableBannerTitle != null) typography.headline(cableBannerTitle, typography.headingSp());
        if (cableBannerBody != null) typography.body(cableBannerBody, typography.bodySp());
        if (heatMeter != null) typography.body(heatMeter, typography.bodySp());
        if (batteryNotice != null) typography.body(batteryNotice, typography.bodySp());
        for (PaneViews pane : paneViews.values()) {
            typography.headline(pane.heading, typography.headingSp());
            typography.kicker(pane.kicker);
            typography.byline(pane.byline);
            typography.state(pane.state);
            typography.tabular(pane.state);
            typography.state(pane.speed);
            typography.body(pane.answer, answerBodySp());
            if (pane.working != null) {
                typography.state(pane.working);
                typography.state(pane.workingCount);
                pane.workingSpans.line = "";
                updateWorking(pane);
            }
        }
        if (notes != null) typography.body(notes, typography.bodySp());
        if (noSelectionMessage != null) typography.body(noSelectionMessage, typography.bodySp());
        if (noSelectionButton != null) typography.body(noSelectionButton, typography.bodySp());
        if (settingsDialog != null && settingsDialog.isShowing()) {
            typography.defaults(settingsDialog.getWindow().getDecorView());
        }
        restyleTopicChipRowTypography(historyTopicChipRow);
        restyleTopicChipRowTypography(notebookTopicChipRow);
    }

    private void showSettings() {
        showInfo(true);
    }

    private void bindSettingsLists(LinearLayout themeList) {
        themeList.removeAllViews();
        if (DesignTokens.active == DesignTokens.OPTION_C) {
            TextView note = bodyText(getString(R.string.ledger_dark_theme));
            note.setPadding(0, dp(coverMode ? Space.XS : Space.S), 0, 0);
            themeList.addView(note);
            return;
        }
        String currentTheme = uiSettings.themePreference();
        String[] themes = {UiSettings.THEME_DARK, UiSettings.THEME_LIGHT, UiSettings.THEME_SYSTEM};
        for (String id : themes) {
            boolean selected = id.equals(currentTheme);
            InfoDisplayLayoutRow.RadioRow row = InfoDisplayLayoutRow.radioRow(this,
                    getString(UiSettings.themeCaption(id)), themeColor(R.color.newspaper_ink),
                    themeColor(R.color.newspaper_paper), themeColor(R.color.newspaper_stroke),
                    typography.bodySp(), 48);
            typography.body(row, typography.bodySp());
            InfoDisplayLayoutRow.select(row, selected);
            final String choice = id;
            row.setOnClickListener(view -> {
                if (!uiSettings.setTheme(choice)) return;
                applyUi();
                if (infoDialog != null && infoDialog.isShowing()) {
                    InfoPageBuilder.setRowValue(infoDialog.findViewById(R.id.info_theme_value),
                            getString(R.string.info_field_theme),
                            getString(UiSettings.themeCaption(choice)));
                }
                updateOptionRows(themeList, themes, choice);
            });
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            params.topMargin = dp(coverMode ? Space.XS : Space.S);
            themeList.addView(row, params);
        }
    }

    private void updateOptionRows(LinearLayout list, String[] ids, String selected) {
        for (int i = 0; i < ids.length && i < list.getChildCount(); i++) {
            InfoDisplayLayoutRow.select((RadioButton) list.getChildAt(i), ids[i].equals(selected));
        }
    }

    /** Keep the results clear of the bottom dock. */
    private void applyResultsContentPadding() {
        View content = resultsContent;
        int notesH = 0;
        if (!frontPageEnabled && notesDock != null && notesDock.getVisibility() == View.VISIBLE) {
            notesH = notesDock.getHeight();
            if (notesH <= 0) notesH = currentNotesSheetHeight();
        }
        int bottom = NotesSheet.contentBottomPad(notesH, 0, collapsedDockReserve(),
                dp(LaneCardLayout.CARD_GAP_DP));
        if (content != null) {
            content.setPadding(dp(12), dp(4), dp(12), bottom);
        }
        if (resultsScroll != null) {
            resultsScroll.setClipToPadding(true);
            resultsScroll.setPadding(resultsScroll.getPaddingLeft(), resultsScroll.getPaddingTop(),
                    resultsScroll.getPaddingRight(), 0);
        }
        applyScreenBottomReserve();
    }

    private static View findDockAccessibilityFocus(View view) {
        if (view == null) return null;
        if (view.isAccessibilityFocused()) return view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                View focused = findDockAccessibilityFocus(group.getChildAt(i));
                if (focused != null) return focused;
            }
        }
        return null;
    }

    private boolean canRestoreDockAccessibilityFocus(View target) {
        if (!target.isAttachedToWindow() || !target.isShown()
                || !target.isImportantForAccessibility()) return false;
        boolean inDock = false;
        for (View view = target; view != null; ) {
            if (view == bottomDock) inDock = true;
            if (view.getWidth() == 0 || view.getHeight() == 0
                    || view.getImportantForAccessibility()
                    == View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS) return false;
            ViewParent parent = view.getParent();
            view = parent instanceof View ? (View) parent : null;
        }
        return inDock;
    }

    private int collapsedDockReserve() {
        // A dock stepped aside while typing (INVISIBLE) keeps its reserve: the page never jumps.
        if (bottomDock == null || bottomDock.getVisibility() == View.GONE) return 0;
        if (frontPageEnabled) {
            int height = bottomDock.getHeight();
            if (height <= 0) {
                for (int i = 0; i < bottomDock.getChildCount(); i++) {
                    View child = bottomDock.getChildAt(i);
                    height += Math.max(child.getMeasuredHeight(), child.getHeight());
                }
            }
            return height;
        }
        return notesCollapsedH();
    }

    private void applyScreenBottomReserve() {
        if (screen == null) return;
        int reserve = collapsedDockReserve();
        screen.setPadding(insetLeft, insetTop, insetRight, insetBottom + reserve);
        applyBottomDockInsets(insetLeft, insetRight, insetBottom);
    }

    private void setupNotesDock() {
        FrameLayout stage = findViewById(R.id.results_stage);
        if (stage == null || notesCard == null) return;
        if (notesDock == null) {
            boolean largeFontInner = NewspaperLayoutDecision.stackedHeader(
                    getResources().getConfiguration().fontScale, compactLayout, landscapeLayout);
            notesDock = new LinearLayout(this);
            notesDock.setOrientation(LinearLayout.VERTICAL);
            notesTabRow = new LinearLayout(this);
            notesTabRow.setOrientation(LinearLayout.HORIZONTAL);
            notesTabRow.setGravity(Gravity.CENTER_HORIZONTAL);
            notesTab = new LinearLayout(this);
            notesTab.setOrientation(LinearLayout.HORIZONTAL);
            notesTab.setGravity(Gravity.CENTER);
            notesTab.setPadding(dp(Space.L), dp(8), dp(Space.L), dp(Space.S));
            if (largeFontInner) notesTab.setMinimumHeight(dp(NotesSheet.TAB_DP));
            notesTab.setClickable(true);
            notesTab.setFocusable(true);
            notesTab.setId(R.id.notes_tab);
            notesTab.setAccessibilityDelegate(mastheadButtonRole());
            notesTab.setOnClickListener(view -> {
                openNotesPage();
            });
            notesTabLabel = labelText(NotesSheet.tabLabel(0));
            typography.kicker(notesTabLabel);
            notesTab.addView(notesTabLabel);
            notesTabRow.addView(notesTab, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    largeFontInner ? LinearLayout.LayoutParams.WRAP_CONTENT : dp(NotesSheet.TAB_DP)));
            // A clear strip above the tab makes it a 48 dp touch target without a bigger tab.
            notesTabRow.setPadding(0, dp(NotesSheet.TAB_SLOP_DP), 0, 0);
            if (largeFontInner) notesTabRow.setMinimumHeight(dp(NotesSheet.TAB_TOUCH_DP));
            notesTabRow.addOnLayoutChangeListener((view, l, t, r, b, ol, ot, or, ob) -> {
                Rect hit = new Rect();
                notesTab.getHitRect(hit);
                hit.top = 0;
                int need = Math.max(0, dp(48) - hit.width());
                hit.left -= need / 2;
                hit.right += need - need / 2;
                // Shift back inside the row instead of clipping, so the target stays 48 dp wide.
                if (hit.left < 0) hit.offset(-hit.left, 0);
                if (hit.right > r - l) hit.offset((r - l) - hit.right, 0);
                hit.left = Math.max(0, hit.left);
                view.setTouchDelegate(new TouchDelegate(hit, notesTab));
                applyCoverNotesMastheadClearance();
                if (largeFontInner && b - t != ob - ot) {
                    view.post(() -> applyNotesSheetHeight(NotesSheet.height(notesSheetState,
                            notesCollapsedH(), notesHalfH(), notesFullH())));
                }
            });
            notesDock.addView(notesTabRow, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    largeFontInner ? LinearLayout.LayoutParams.WRAP_CONTENT
                            : dp(NotesSheet.TAB_TOUCH_DP)));
            detach(notesCard);
            notesCard.setLayoutTransition(null);
            notesCard.setMinimumHeight(0);
            notesCard.setVisibility(View.VISIBLE);
            if (notes != null) {
                ViewParent parent = notes.getParent();
                if (parent instanceof ViewGroup) ((ViewGroup) parent).removeView(notes);
                notebookControls.addView(notes, new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
            }
            notesDock.addView(notesCard, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, 0));
            bottomDock = new LinearLayout(this);
            bottomDock.setOrientation(LinearLayout.VERTICAL);
            FrameLayout.LayoutParams dockParams = new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM);
            bottomDock.addView(notesDock, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));
            if (frontPageEnabled) {
                notesDock.setVisibility(View.GONE);
                LinearLayout composer = composerView();
                if (composer != null) {
                    composer.setId(R.id.front_composer);
                    detach(composer);
                    bottomDock.addView(composer, new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT));
                }
                frontThumbBar = new ThumbBar(this, palette,
                        getResources().getConfiguration().fontScale,
                        ThumbBarPolicy.Destination.ASK);
                frontThumbBar.setId(R.id.thumb_bar);
                frontThumbBar.setOnDestinationSelectedListener(destination -> {
                    switch (destination) {
                        case ASK:
                            if (notesPageRoot != null) closeNotesPage();
                            break;
                        case NOTES:
                            openNotesPage();
                            break;
                        case INFO:
                            if (notesPageRoot != null) closeNotesPage();
                            frontThumbBar.setSelectedDestination(ThumbBarPolicy.Destination.INFO);
                            showInfo();
                            break;
                        default: throw new AssertionError(destination);
                    }
                });
                bottomDock.addView(frontThumbBar, new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT));
            }
            notesOverlayHost().addView(bottomDock, dockParams);
            applyPageAccessibility(); // a dock made under an open editor starts hidden too
            applyScreenBottomReserve();
            notesTab.setOnTouchListener(notesSheetTouchListener());
            notesTab.setOnDragListener(notesTargetListener());
            notesCard.setOnDragListener(notesTargetListener());
            stage.addOnLayoutChangeListener((view, left, top, right, bottom,
                    oldLeft, oldTop, oldRight, oldBottom) -> {
                if (notesPageRoot != null) {
                    return;
                }
                if (notesSheetDragging) return;
                if (notesSpringCallback != null) {
                    if (bottom - top != oldBottom - oldTop) {
                        notesSpringTarget = NotesSheet.height(notesSheetState,
                                notesCollapsedH(), notesHalfH(), notesFullH());
                    }
                    return;
                }
                if (notesSheetAnimator != null && notesSheetAnimator.isRunning()) return;
                if (bottom - top != oldBottom - oldTop) {
                    applyNotesSheetHeight(NotesSheet.height(notesSheetState,
                            notesCollapsedH(), notesHalfH(), notesFullH()));
                }
            });
            bottomDock.addOnLayoutChangeListener((view, left, top, right, bottom,
                    oldLeft, oldTop, oldRight, oldBottom) -> {
                if (bottom - top != oldBottom - oldTop) applyResultsContentPadding();
            });
        }
        boolean show = !frontPageEnabled && NotesSheet.available(coverMode);
        notesDock.setVisibility(show ? View.VISIBLE : View.GONE);
        if (frontThumbBar != null) frontThumbBar.updateFontScale(
                getResources().getConfiguration().fontScale);
        applyDockVisibility();
        applyResultsContentPadding();
        updateNotesTab();
        styleNotesDock();
        if (show) {
            applyNotesSheetHeight(NotesSheet.height(notesSheetState,
                    notesCollapsedH(), notesHalfH(), notesFullH()));
        }
    }

    private void openNotesPage() {
        if (notesCard == null || bottomDock == null) return;
        if (notesPageRoot == null) {
            notesImeVisible = false;
            notesPageRoot = new FrameLayout(this);
            notesPageRoot.setClickable(true);
            notesPageRoot.setBackgroundColor(themeColor(R.color.newspaper_paper));
            LinearLayout page = new LinearLayout(this);
            page.setOrientation(LinearLayout.VERTICAL);
            int gutter = dp(NotesPageLayout.latestOnly(panel) ? Space.XS : Space.S);
            page.setPadding(gutter, dp(Space.XS), gutter, dp(Space.XS));
            notesPageHeader = new LinearLayout(this);
            notesPageHeader.setGravity(Gravity.CENTER_VERTICAL);
            notesPageHeader.setMinimumHeight(dp(48));
            TextView back = outlineButton(getString(R.string.notes_back));
            back.setId(R.id.notes_page_back);
            back.setContentDescription(getString(R.string.notes_back_description));
            back.setMinHeight(dp(48));
            back.setMinimumWidth(dp(48));
            back.setSingleLine(true);
            back.setEllipsize(TextUtils.TruncateAt.END);
            back.setOnClickListener(view -> dismissNotesLayer());
            back.setFocusable(true);
            notesPageHeader.addView(back, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            TextView notebookName = outlineButton("");
            notebookName.setId(R.id.notes_notebook_picker);
            notebookName.setSingleLine(true);
            notebookName.setEllipsize(TextUtils.TruncateAt.END);
            notebookName.setContentDescription(getString(R.string.notes_choose_notebook_title));
            notebookName.setOnClickListener(view -> navigateNotes(this::chooseNotebook));
            notebookName.setMinHeight(dp(48));
            notesPageHeader.addView(notebookName, new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            Button menu = outlineButton(getString(R.string.notes_editor_menu_title));
            menu.setId(R.id.notes_rewrite);
            menu.setMinWidth(dp(48));
            menu.setMinHeight(dp(48));
            menu.setOnClickListener(view -> showNoteMenu());
            notesPageHeader.addView(menu, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            page.addView(notesPageHeader, new LinearLayout.LayoutParams(
                    -1, LinearLayout.LayoutParams.WRAP_CONTENT));
            notebookTabRow = new LinearLayout(this);
            notebookTabRow.setAccessibilityDelegate(new View.AccessibilityDelegate() {
                @Override public void onInitializeAccessibilityNodeInfo(View host,
                        AccessibilityNodeInfo info) {
                    super.onInitializeAccessibilityNodeInfo(host, info);
                    info.setCollectionInfo(AccessibilityNodeInfo.CollectionInfo.obtain(
                            1, NotebookTabs.Tab.values().length, false,
                            AccessibilityNodeInfo.CollectionInfo.SELECTION_MODE_SINGLE));
                }
            });
            for (NotebookTabs.Tab tab : NotebookTabs.Tab.values()) addNotebookTab(tab);
            page.addView(notebookTabRow, touchParams());
            detach(notesCard);
            notesCard.removeView(notesNotebookScroll);
            notesNotebookScroll.removeView(notebookControls);
            notesCard.addView(notebookControls, new LinearLayout.LayoutParams(-1, 0, 1f));
            int listIndex = notebookControls.indexOfChild(notebookRowsScroll);
            dockNotebookRowsParams = notebookRowsScroll.getLayoutParams();
            notebookControls.removeView(notebookRowsScroll);
            notebookRail = new TimelineRailView(this, typography, palette);
            int railWidth = NotebookTimeline.hitPx(0, getResources().getDisplayMetrics().density);
            notebookRail.setMinimumWidth(railWidth);
            notebookRail.setOnJump(this::jumpNotebookRail);
            notesListViewport = new FrameLayout(this) {
                @Override protected void dispatchDraw(Canvas canvas) {
                    super.dispatchDraw(canvas);
                    notebookRail.drawBubble(canvas, getWidth());
                }
            };
            notesListViewport.addView(notebookRowsScroll, new FrameLayout.LayoutParams(-1, -1));
            notesListViewport.addView(notebookRail, new FrameLayout.LayoutParams(railWidth, -1, Gravity.END));
            notebookControls.addView(notesListViewport, listIndex, new LinearLayout.LayoutParams(-1, 0, 1f));
            notesPanes = new LinearLayout(this);
            notesPanes.addView(notesCard, new LinearLayout.LayoutParams(0, -1));
            notesDetail = new LinearLayout(this);
            notesDetail.setOrientation(LinearLayout.VERTICAL);
            notesDetail.setBackground(panelDrawable(palette.stroke()));
            notesDetailEmpty = bodyText(getString(R.string.notes_select_note));
            notesDetailEmpty.setGravity(Gravity.CENTER);
            notesDetailEmpty.setPadding(dp(16), dp(16), dp(16), dp(16));
            notesDetail.addView(notesDetailEmpty, new LinearLayout.LayoutParams(-1, 0, 1f));
            notesPanes.addView(notesDetail, new LinearLayout.LayoutParams(0, -1));
            page.addView(notesPanes, new LinearLayout.LayoutParams(-1, 0, 1f));
            notesPageRoot.addView(page, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            notesPageRoot.setId(R.id.notes_page);
            noteUndoBar = outlineLabel(getString(R.string.notes_deleted_undo));
            noteUndoBar.setId(R.id.notes_undo_delete);
            noteUndoBar.setContentDescription(getString(R.string.notes_undo_delete_description));
            noteUndoBar.setBackgroundColor(themeColor(R.color.newspaper_paper));
            noteUndoBar.setVisibility(View.GONE);
            configureNoteDeleteUndo();
            if (noteUndoQueue.pending()) noteUndoBar.setVisibility(View.VISIBLE);
            noteUndoBar.setMinHeight(dp(52));
            page.addView(noteUndoBar, new LinearLayout.LayoutParams(-1, -2));
            notesPageRoot.setOnApplyWindowInsetsListener((view, insets) -> {
                int left = insets.getSystemWindowInsetLeft();
                int top = insets.getSystemWindowInsetTop();
                int right = insets.getSystemWindowInsetRight();
                int bottom = insets.getSystemWindowInsetBottom();
                if (Build.VERSION.SDK_INT >= 30) {
                    Insets safe = insets.getInsets(WindowInsets.Type.systemBars()
                            | WindowInsets.Type.displayCutout());
                    Insets ime = insets.getInsets(WindowInsets.Type.ime());
                    left = safe.left;
                    top = safe.top;
                    right = safe.right;
                    notesImeVisible = insets.isVisible(WindowInsets.Type.ime());
                    bottom = NotesPageLayout.overlayBottom(safe.bottom, ime.bottom);
                    updateCoverEditorChrome();
                }
                view.setPadding(left, top, right, bottom);
                return insets;
            });
            notesOverlayHost().addView(notesPageRoot, new FrameLayout.LayoutParams(-1, -1));
            notesPageRoot.requestApplyInsets();
            notesPageRoot.getViewTreeObserver().addOnGlobalLayoutListener(layoutNotebookRail);
            notebookRowsScroll.setOnScrollChangeListener((view, x, y, oldX, oldY) -> syncNotebookRail());
            topicChipRow.resetSelection(TopicEntries.notebookScope(activeNotebookId));
            renderNotebookList();
        }
        applyCoverNotesControls();
        notesCard.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
        applyDockVisibility();
        registerNotesBack();
        setNoteEditorVisible(notesPageEditor);
        applyPageAccessibility();
    }

    private TextView outlineLabel(String text) {
        TextView label = labelText(text);
        label.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        label.setPadding(dp(16), 0, dp(16), 0);
        label.setTextColor(themeColor(R.color.newspaper_ink));
        return label;
    }

    private void queueNoteDelete(NotebookStore.Note note) {
        if (noteUndoQueue.pending()) commitPendingNoteDelete();
        handler.removeCallbacks(hideRewriteUndo);
        appliedRewrite = null;
        if (note.id.equals(activeNoteId)) flushActiveNote();
        notebookStore.queueDelete(note.id, System.currentTimeMillis() + NoteUndoQueue.WINDOW_MS);
        noteUndoQueue.enqueue(note);
        invalidateTopicScope(TopicEntries.notebookScope(note.notebookId));
        writeTurnMemory(memory -> memory.removeNote(note.id));
        if (note.id.equals(activeNoteId)) {
            noteCache.remove(note.id);
            if (notesPageEditor) leaveNoteEditor();
            else {
                activeNoteId = "";
                setNoteTextFromStore("");
            }
        }
        configureNoteDeleteUndo();
        renderNotebookList();
        if (noteUndoBar != null) {
            noteUndoBar.setVisibility(View.VISIBLE);
            noteUndoBar.setText(getString(R.string.notes_deleted_undo));
        }
        handler.removeCallbacks(commitNoteDelete);
        noteDeleteAt = SystemClock.elapsedRealtime() + NoteUndoQueue.WINDOW_MS;
        handler.postDelayed(commitNoteDelete, NoteUndoQueue.WINDOW_MS);
    }

    private void restorePendingNoteDelete() {
        long now = System.currentTimeMillis();
        NotebookStore.PendingDelete pending = notebookStore.pendingDelete(now);
        if (pending != null) {
            long remaining = Math.min(NoteUndoQueue.WINDOW_MS, pending.expiresAtMs() - now);
            noteUndoQueue.enqueue(pending.note());
            noteDeleteAt = SystemClock.elapsedRealtime() + remaining;
            handler.postDelayed(commitNoteDelete, remaining);
        }
        renderNotebookList();
    }

    private void configureNoteDeleteUndo() {
        if (noteUndoBar == null) return;
        noteUndoBar.setContentDescription(getString(R.string.notes_undo_delete_description));
        noteUndoBar.setOnClickListener(view -> {
            handler.removeCallbacks(commitNoteDelete);
            NotebookStore.Note note = noteUndoQueue.undo();
            if (note != null) {
                notebookStore.undoDelete();
                indexNoteInTurnMemory(note);
                renderNotebookList();
            }
            noteUndoBar.setVisibility(View.GONE);
        });
    }

    private void commitPendingNoteDelete() {
        NotebookStore.Note note = noteUndoQueue.expire();
        if (note != null && notebookStore != null) {
            notebookStore.deleteNote(note.id);
            invalidateTopicScope(TopicEntries.notebookScope(note.notebookId));
            writeTurnMemory(memory -> memory.removeNote(note.id));
        }
        if (noteUndoBar != null) noteUndoBar.setVisibility(View.GONE);
        renderNotebookList();
    }

    private void closeNotesPage() {
        if (notesPageRoot == null) return;
        if (notesPageEditor) leaveNoteEditor();
        closeRewritePanel();
        handler.removeCallbacks(hideRewriteUndo);
        appliedRewrite = null;
        saveActiveNote(notes.getText().toString());
        detach(notesCard);
        notesPageRoot.getViewTreeObserver().removeOnGlobalLayoutListener(layoutNotebookRail);
        notebookRowsScroll.setOnScrollChangeListener(null);
        pendingRailJump = null;
        pendingNotebookScrollY = -1;
        notebookChatHistory = null;
        notebookChatHistoryLoaded = false;
        notebookList.setPadding(0, 0, 0, 0);
        int listIndex = notebookControls.indexOfChild(notesListViewport);
        notesListViewport.removeAllViews();
        notebookControls.removeView(notesListViewport);
        notesListViewport = null;
        notebookRail = null;
        notebookControls.addView(notebookRowsScroll, listIndex, dockNotebookRowsParams);
        dockNotebookRowsParams = null;
        notesCard.removeView(notebookControls);
        notesNotebookScroll.addView(notebookControls);
        notesCard.addView(notesNotebookScroll, new LinearLayout.LayoutParams(-1, 0, 1f));
        notesPageRoot.removeAllViews();
        notesPageHeader = null;
        notebookTabRow = null;
        notesPanes = null;
        notesDetail = null;
        notesDetailEmpty = null;
        detach(notesPageRoot);
        notesPageRoot = null;
        unregisterNotesBack();
        (frontPageEnabled ? notesDock : bottomDock).addView(notesCard,
                new LinearLayout.LayoutParams(-1, 0));
        notesPageEditor = false;
        renderNotebookList();
        if (frontThumbBar != null) frontThumbBar.setSelectedDestination(ThumbBarPolicy.Destination.ASK);
        setNoteEditorVisible(false);
        applyDockVisibility();
        applyPageAccessibility();
    }

    private void setNoteEditorVisible(boolean editor) {
        boolean showNotes = NotebookTabs.showNotes(notebookTabRow != null, editor, notebookTab);
        boolean split = showNotes && notesPanes != null && NotesPageLayout.split(panel, formFactor.layout);
        if (notesPanes != null) {
            int listWeight = split ? NotesPageLayout.listPercent(panel, formFactor.layout) : 100;
            notesCard.setLayoutParams(new LinearLayout.LayoutParams(0, -1, listWeight));
            LinearLayout.LayoutParams detail = new LinearLayout.LayoutParams(0, -1,
                    split ? 100 - listWeight : 100);
            if (split) detail.setMarginStart(dp(Space.S));
            notesDetail.setLayoutParams(detail);
            notesCard.setVisibility(!editor || split ? View.VISIBLE : View.GONE);
            notesDetail.setVisibility(editor || split ? View.VISIBLE : View.GONE);
            notesDetailEmpty.setVisibility(editor ? View.GONE : View.VISIBLE);
            notesListViewport.setVisibility(editor && !split ? View.GONE : View.VISIBLE);
            updateNotebookRail();
        } else {
            notesCard.setVisibility(View.VISIBLE);
        }
        if (notebookToolbarRow != null) notebookToolbarRow.setVisibility(View.GONE);
        if (notebookRowsScroll != null) notebookRowsScroll.setVisibility(editor && !split ? View.GONE : View.VISIBLE);
        renderNotebookTopicChips(TopicEntries.notebookScope(activeNotebookId));
        if (notebookHeaderRow != null) notebookHeaderRow.setVisibility(
                editor || notesPageRoot != null ? View.GONE : View.VISIBLE);
        if (notes != null) notes.setVisibility(editor ? View.VISIBLE : View.GONE);
        if (notebookTabRow != null) notebookTabRow.setVisibility(
                notesPageRoot != null && !editor ? View.VISIBLE : View.GONE);
        if (addNoteButton != null) addNoteButton.setVisibility(
                showNotes && (!editor || split) ? View.VISIBLE : View.GONE);
        if (addNotebookButton != null) addNotebookButton.setVisibility(editor || notesPageRoot != null ? View.GONE : View.VISIBLE);
        if (rewriteButton != null) rewriteButton.setVisibility(View.GONE);
        if (notesPageHeader != null) {
            NotebookStore.Notebook active = activeNotebook();
            TextView back = (TextView) notesPageHeader.getChildAt(0);
            back.setContentDescription(editor
                    ? getString(R.string.notes_back_to_list, active == null ? "" : active.title)
                    : getString(R.string.notes_back_description));
            View name = notesPageHeader.getChildAt(1);
            name.setVisibility(editor && !split ? View.GONE : View.VISIBLE);
            name.setContentDescription(active == null ? "" : getString(
                    R.string.notes_choose_notebook, active.title));
            if (name instanceof TextView && active != null) ((TextView) name).setText(active.title);
            notesPageHeader.getChildAt(2).setVisibility(editor ? View.VISIBLE : View.GONE);
            if (editor && !split) {
                LinearLayout.LayoutParams backParams = (LinearLayout.LayoutParams)
                        back.getLayoutParams();
                backParams.width = 0;
                backParams.weight = 1f;
                back.setLayoutParams(backParams);
            } else {
                LinearLayout.LayoutParams backParams = (LinearLayout.LayoutParams)
                        back.getLayoutParams();
                backParams.width = ViewGroup.LayoutParams.WRAP_CONTENT;
                backParams.weight = 0f;
                back.setLayoutParams(backParams);
            }
        }
        if (notesPageRoot != null) applyDockVisibility();
    }

    private void leaveNoteEditor() {
        closeRewritePanel();
        if (noteEditorForm != null) {
            InputMethodManager keyboard = getSystemService(InputMethodManager.class);
            if (keyboard != null) keyboard.hideSoftInputFromWindow(notes.getWindowToken(), 0);
            detach(notes);
            detach(noteEditorForm);
            noteEditorForm = null;
            coverEditorActions = null;
            if (coverMode) notes.setHint(R.string.notes_empty_hint);
            if (notesPageHeader != null) notesPageHeader.setVisibility(View.VISIBLE);
            noteEditorError = null;
            noteTitleInput = null;
            noteRewriteAction = null;
            noteSaveAction = null;
            notes.setRuled(true);
            notes.setError(null);
            notes.setMinLines(0);
            notes.setMaxLines(Integer.MAX_VALUE);
            notes.setPadding(0, 8, 0, 0);
            notes.setBackgroundColor(themeColor(R.color.newspaper_paper));
            notebookControls.addView(notes, new LinearLayout.LayoutParams(-1, 0, 1f));
        }
        activeNoteId = "";
        setNoteTextFromStore("");
        notesPageEditor = false;
        setNoteEditorVisible(false);
        renderNotebookList();
    }

    private void dismissNotesLayer() {
        if (rewritePanel != null) closeRewritePanel();
        else if (notesPageEditor) confirmNoteNavigation(() -> leaveNoteEditor());
        else closeNotesPage();
    }

    private void registerNotesBack() {
        if (Build.VERSION.SDK_INT < 33 || notesBackCallback != null) return;
        android.window.OnBackInvokedCallback callback = () -> {
            dismissNotesLayer();
        };
        notesBackCallback = callback;
        getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback);
    }

    private void unregisterNotesBack() {
        if (Build.VERSION.SDK_INT < 33 || notesBackCallback == null) return;
        getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(
                (android.window.OnBackInvokedCallback) notesBackCallback);
        notesBackCallback = null;
    }

    private void styleNotesDock() {
        if (notesTab != null) {
            notesTab.setBackground(landscapeLayout
                    ? (notesDragActive ? panelDrawable(palette.ink()) : null)
                    : folderTabDrawable(notesDragActive));
        }
        if (notesCard != null && !notesDragActive) {
            notesCard.setBackground(panelDrawable(palette.stroke()));
        }
        if (notesTabLabel != null) {
            notesTabLabel.setTextColor(notesConfirming
                    ? parseHex(palette.ok())
                    : themeColor(R.color.you_asked_label));
        }
    }

    private GradientDrawable folderTabDrawable(boolean highlight) {
        GradientDrawable tab = new GradientDrawable();
        tab.setColor(themeColor(R.color.newspaper_paper));
        tab.setStroke(highlight ? dp(2) : cardStrokePx(),
                parseHex(highlight ? palette.ink() : palette.stroke()));
        float radius = dp(10);
        tab.setCornerRadii(new float[]{radius, radius, radius, radius, 0, 0, 0, 0});
        return tab;
    }

    private void updateNotesTab() {
        if (notesTabLabel == null) return;
        if (notesConfirming) {
            notesTabLabel.setText(getString(R.string.notes_saved));
            notesTabLabel.setTextColor(parseHex(palette.ok()));
        } else {
            int count = notebookStore == null ? NotesSheet.noteCount(notes == null ? ""
                    : notes.getText()) : notebookStore.notes(activeNotebookId).size();
            notesTabLabel.setText(typography.readerEnabled()
                    ? count <= 0 ? getString(R.string.reader_notes_label)
                    : getString(R.string.reader_notes_count, count)
                    : NotesSheet.tabLabel(count));
            notesTabLabel.setTextColor(themeColor(R.color.you_asked_label));
        }
        if (notesTab != null) {
            boolean open = notesSheetState != NotesSheet.State.COLLAPSED;
            notesTab.setContentDescription(getString(open
                    ? R.string.notes_tab_close : R.string.notes_tab_open));
        }
        styleNotesDock();
    }

    private void showNotesConfirmation() {
        if (notesTabLabel == null) return;
        notesConfirming = true;
        handler.removeCallbacks(hideNotesConfirmRunnable);
        updateNotesTab();
        handler.postDelayed(hideNotesConfirmRunnable, NotesSheet.CONFIRM_MS);
    }

    private final Runnable hideNotesConfirmRunnable = () -> {
        notesConfirming = false;
        updateNotesTab();
    };

    private int notesCollapsedH() {
        return NotesSheet.collapsedTabHeightPx(landscapeLayout,
                notesTabRow == null ? 0 : notesTabRow.getHeight(), dp(NotesSheet.TAB_TOUCH_DP));
    }

    private ViewGroup notesOverlayHost() {
        if (screen != null && screen.getParent() instanceof FrameLayout) {
            return (ViewGroup) screen.getParent();
        }
        return findViewById(R.id.results_stage);
    }

    private void bringNotesDockToFront() {
        bottomDock.bringToFront();
    }

    private void applyBottomDockInsets(int left, int right, int bottom) {
        if (bottomDock == null) return;
        ViewGroup.LayoutParams raw = bottomDock.getLayoutParams();
        if (!(raw instanceof ViewGroup.MarginLayoutParams)) return;
        ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) raw;
        if (lp.leftMargin == left && lp.rightMargin == right && lp.bottomMargin == bottom) return;
        lp.leftMargin = left;
        lp.rightMargin = right;
        lp.bottomMargin = bottom;
        bottomDock.setLayoutParams(lp);
    }

    private int notesSheetAvailable() {
        int available = 0;
        ViewGroup host = notesOverlayHost();
        int hostH = host != null ? host.getHeight() : 0;
        if (hostH <= 0 && screen != null) hostH = screen.getHeight();
        available = Math.max(0, hostH - insetTop - insetBottom);
        if (available <= 0 && screen != null) {
            // Before insets land, fall back to the laid-out screen height.
            available = Math.max(0, screen.getHeight());
        }
        return Math.max(notesCollapsedH(), available);
    }

    private int notesHalfH() {
        if (!coverMode && notesSheetState != NotesSheet.State.COLLAPSED) return notesFullH();
        return NotesSheet.halfHeight(notesSheetAvailable(), notesCollapsedH());
    }

    private int notesFullH() {
        return NotesSheet.fullHeight(notesSheetAvailable(), notesCollapsedH());
    }

    private int currentNotesSheetHeight() {
        if (notesCard == null || notesCard.getLayoutParams() == null) return notesCollapsedH();
        return notesCollapsedH() + Math.max(0, notesCard.getLayoutParams().height);
    }

    private void applyNotesSheetHeight(int total) {
        if (notesCard == null || notesPageRoot != null) return;
        int body = Math.max(0, total - notesCollapsedH());
        notesCard.setImportantForAccessibility(body > 0 ? View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
                : View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        ViewGroup.LayoutParams params = notesCard.getLayoutParams();
        if (params == null) return;
        params.width = ViewGroup.LayoutParams.MATCH_PARENT;
        params.height = body;
        notesCard.setLayoutParams(params);
        notesCard.setVisibility(View.VISIBLE);
        notesCard.setAlpha(1f);
        notesCard.setBackground(panelDrawable(palette.stroke()));
        if (notes != null && !notesPageEditor) {
            ViewGroup.LayoutParams editorParams = notes.getLayoutParams();
            if (editorParams == null) {
                editorParams = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        body > 0 ? LinearLayout.LayoutParams.MATCH_PARENT : 0);
                notes.setLayoutParams(editorParams);
            } else {
                editorParams.width = ViewGroup.LayoutParams.MATCH_PARENT;
                if (coverMode && CoverScreenPolicy.hideSummaryForNotes(coverMode, notesSheetState)
                        && editorParams instanceof LinearLayout.LayoutParams) {
                    LinearLayout.LayoutParams weighted = (LinearLayout.LayoutParams) editorParams;
                    weighted.height = 0;
                    weighted.weight = 1f;
                } else {
                    editorParams.height = body > 0 ? ViewGroup.LayoutParams.MATCH_PARENT : 0;
                }
                notes.setLayoutParams(editorParams);
            }
            notes.setVisibility(View.VISIBLE);
            notes.setMinHeight(coverMode && CoverScreenPolicy.hideSummaryForNotes(coverMode, notesSheetState)
                    ? dp(NotesCompact.editorMinDp(notes.getText())) : 0);
            notes.setBackgroundColor(themeColor(R.color.newspaper_paper));
        }
        if (bottomDock != null) {
            bringNotesDockToFront();
            bottomDock.requestLayout();
        } else if (bottomDock == null && notesDock != null) {
            notesDock.bringToFront();
            notesDock.requestLayout();
        }
        notesCard.requestLayout();
        notesCard.invalidate();
        applyResultsContentPadding();
    }

    private void cancelNotesSheetMotion() {
        if (notesSheetAnimator != null) {
            notesSheetAnimator.cancel();
            notesSheetAnimator = null;
        }
        if (notesSpringCallback != null) {
            Choreographer.getInstance().removeFrameCallback(notesSpringCallback);
            notesSpringCallback = null;
        }
    }

    private void setNotesSheetState(NotesSheet.State state, boolean animate) {
        setNotesSheetState(state, animate, 0f);
    }

    private void setNotesSheetState(NotesSheet.State state, boolean animate, float velocityPxPerSec) {
        notesSheetState = state;
        applyCoverNotesTimeline();
        applyNotesCompact();
        int target = (coverMode && CoverScreenPolicy.notesOpenFullHeight(coverMode, state))
                || (!coverMode && NotesSheet.openFullHeight(state))
                ? notesFullH()
                : NotesSheet.height(state, notesCollapsedH(), notesHalfH(), notesFullH());
        cancelNotesSheetMotion();
        if (!animate || reduceMotionEnabled) {
            applyNotesSheetHeight(target);
            updateNotesTab();
            return;
        }
        startNotesSpring(target, velocityPxPerSec);
        updateNotesTab();
    }

    private void applyCoverNotesTimeline() {
        if (notebookTimeline == null || notesPageRoot != null) return;
        boolean compact = notesSheetState != NotesSheet.State.COLLAPSED;
        boolean coverOpen = CoverScreenPolicy.hideSummaryForNotes(coverMode, notesSheetState);
        applyCoverNotesControls();
        if (addNotebookButton != null) {
            addNotebookButton.setVisibility(coverOpen ? View.GONE : View.VISIBLE);
        }
        if (notebookRowsScroll != null && !coverOpen) {
            ViewGroup.LayoutParams params = notebookRowsScroll.getLayoutParams();
            params.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            notebookRowsScroll.setLayoutParams(params);
        }
        if (notesNotebookScroll != null) notesNotebookScroll.setFillViewport(
                notesSheetState != NotesSheet.State.COLLAPSED);
        if (coverOpen) {
            notebookControls.requestLayout();
        }
        if (!coverMode) return;
        if (compact && notebookTimelineFullLabel != null) {
            @SuppressWarnings("unchecked")
            List<NotebookTimeline.Tick> ticks = (List<NotebookTimeline.Tick>) notebookTimeline.getTag();
            String date = ticks == null || ticks.isEmpty() ? ""
                    : timelineLabel(ticks.get(0));
            notebookTimeline.setText(NotesSheet.compactTimelineLabel(date));
        } else if (notebookTimelineFullLabel != null) {
            notebookTimeline.setText(notebookTimelineFullLabel);
        }
        notebookTimeline.setContentDescription(getString(R.string.notes_timeline_description));
        notebookTimeline.setMaxLines(compact ? 1 : Integer.MAX_VALUE);
        notebookTimeline.setSingleLine(compact);
        if (compact) {
            notebookTimeline.setMinHeight(NotesSheet.coverTimelineHeightPx(
                    notebookTimeline.getLineHeight() + notebookTimeline.getPaddingTop()
                            + notebookTimeline.getPaddingBottom(),
                    dp(NotesSheet.TAB_TOUCH_DP)));
            notebookTimeline.setEllipsize(TextUtils.TruncateAt.END);
        } else {
            notebookTimeline.setMinHeight(0);
            notebookTimeline.setEllipsize(null);
        }
        applyCoverNotesMastheadClearance();
    }

    /** True while the open cover Notes sheet has hidden Info and Settings at large font. */
    private boolean coverNotesHidPageButtons;

    private void applyCoverNotesMastheadClearance() {
        if (frontPageEnabled || bigMasthead == null || notesTabRow == null || notesTab == null) return;
        boolean reserve = coverMode && notesSheetState != NotesSheet.State.COLLAPSED
                && getResources().getConfiguration().fontScale >= 1.3f;
        if (!reserve) {
            notesTabRow.setGravity(Gravity.CENTER_HORIZONTAL);
            bigMasthead.setMaxWidth(Integer.MAX_VALUE);
            bigMasthead.setSingleLine(false);
            bigMasthead.setEllipsize(null);
            if (coverNotesHidPageButtons) {
                coverNotesHidPageButtons = false;
                if (info != null) info.setVisibility(View.VISIBLE);
                if (settings != null) settings.setVisibility(View.VISIBLE);
            }
            return;
        }
        // At large font the masthead row has no room for Info and Settings beside the open
        // Notes tab, so the tab takes their place until Notes closes again.
        if (!coverNotesHidPageButtons) {
            coverNotesHidPageButtons = true;
            if (info != null) info.setVisibility(View.GONE);
            if (settings != null) settings.setVisibility(View.GONE);
        }
        notesTabRow.setGravity(Gravity.END);
        bigMasthead.setSingleLine(true);
        bigMasthead.setEllipsize(TextUtils.TruncateAt.END);
        int width = screen.getWidth();
        int tabWidth = Math.max(notesTab.getMeasuredWidth(), notesTab.getWidth());
        bigMasthead.setMaxWidth(NotesSheet.coverMastheadMaxWidthPx(width, tabWidth, dp(12)));
    }

    private void resizeCoverNotesList() {
        if (notesPageRoot != null || !CoverScreenPolicy.hideSummaryForNotes(coverMode, notesSheetState)
                || notebookRowsScroll == null || notebookControls == null
                || notebookList == null || notebookTimeline == null) return;
        int body = Math.max(0, notesFullH() - notesCollapsedH());
        int chrome = notebookHeaderRow.getMeasuredHeight()
                + notebookToolbarRow.getMeasuredHeight()
                + (notebookTopicChipScroll != null
                        && notebookTopicChipScroll.getVisibility() == View.VISIBLE
                        ? notebookTopicChipScroll.getMeasuredHeight() : 0);
        int firstRow = notebookList.getChildCount() == 0 ? 0
                : notebookList.getChildAt(0).getMeasuredHeight();
        int height = NotesSheet.coverListHeightPx(body, chrome,
                notebookList.getMeasuredHeight(), firstRow);
        ViewGroup.LayoutParams params = notebookRowsScroll.getLayoutParams();
        if (params.height != height) {
            params.height = height;
            notebookRowsScroll.setLayoutParams(params);
        }
    }

    private void resizeNotesList() {
        if (notesPageRoot != null) return;
        if (coverMode) {
            resizeCoverNotesList();
            return;
        }
        if (notesSheetState == NotesSheet.State.COLLAPSED || notebookRowsScroll == null
                || notebookList == null || notes == null) return;
        int body = Math.max(0, currentNotesSheetHeight() - notesCollapsedH());
        int chrome = notebookToolbarRow.getMeasuredHeight() + notebookHeaderRow.getMeasuredHeight()
                + (notebookTopicChipScroll != null
                        && notebookTopicChipScroll.getVisibility() == View.VISIBLE
                        ? notebookTopicChipScroll.getMeasuredHeight() : 0);
        int row = notebookList.getChildCount() == 0 ? 0
                : notebookList.getChildAt(0).getMeasuredHeight();
        int list = NotesSheet.innerListHeightPx(body, chrome, notebookList.getMeasuredHeight(), row);
        ViewGroup.LayoutParams listParams = notebookRowsScroll.getLayoutParams();
        if (listParams.height != list) {
            listParams.height = list;
            notebookRowsScroll.setLayoutParams(listParams);
        }
        int line = notes.getLineHeight();
        int editorMin = line * 8;
        notes.setMinHeight(editorMin);
        int available = notesSheetAvailable();
        int desired = NotesSheet.innerOpenHeightPx(available, notesCollapsedH(), chrome,
                row, line, 8);
        if (notesSheetState != NotesSheet.State.COLLAPSED
                && currentNotesSheetHeight() != desired) applyNotesSheetHeight(desired);
    }

    private void applyCoverNotesControls() {
        if (addNoteButton == null || notebookHeaderRow == null || notebookControls == null
                || notebookTimeline == null || notebookToolbarRow == null) return;
        if (notesPageRoot != null) {
            if (addNoteButton.getParent() != notebookControls) {
                ViewParent parent = addNoteButton.getParent();
                if (parent instanceof ViewGroup) ((ViewGroup) parent).removeView(addNoteButton);
                int index = notebookControls.indexOfChild(addNotebookButton);
                notebookControls.addView(addNoteButton, index + 1, touchParams());
            }
            notebookHeaderRow.setVisibility(View.GONE);
            notebookToolbarRow.setVisibility(View.GONE);
            notebookTimeline.setVisibility(View.GONE);
            rewriteButton.setVisibility(View.GONE);
            return;
        }
        notebookTimeline.setVisibility(View.VISIBLE);
        boolean compactCover = notesSheetState != NotesSheet.State.COLLAPSED;
        if (notebookPickerButton != null) {
            LinearLayout.LayoutParams pickerParams = (LinearLayout.LayoutParams)
                    notebookPickerButton.getLayoutParams();
            pickerParams.width = compactCover ? 0 : ViewGroup.LayoutParams.MATCH_PARENT;
            pickerParams.weight = compactCover ? 1f : 0f;
            notebookPickerButton.setLayoutParams(pickerParams);
        }
        ViewParent parent = addNoteButton.getParent();
        if (compactCover && parent != notebookHeaderRow) {
            if (parent instanceof ViewGroup) ((ViewGroup) parent).removeView(addNoteButton);
            notebookHeaderRow.addView(addNoteButton, weightedTouchParams());
        } else if (!compactCover && parent != notebookControls) {
            if (parent instanceof ViewGroup) ((ViewGroup) parent).removeView(addNoteButton);
            int newNotebookIndex = notebookControls.indexOfChild(addNotebookButton);
            notebookControls.addView(addNoteButton, newNotebookIndex + 1, touchParams());
        }
        ViewParent timelineParent = notebookTimeline.getParent();
        if (compactCover) {
            if (timelineParent instanceof ViewGroup && timelineParent != notebookToolbarRow) {
                ((ViewGroup) timelineParent).removeView(notebookTimeline);
            }
            if (notebookTimeline.getParent() != notebookToolbarRow) {
                notebookToolbarRow.addView(notebookTimeline, 0, new LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            }
            if (notebookToolbarRow.getParent() == notebookControls
                    && notebookControls.indexOfChild(notebookToolbarRow) != 0) {
                notebookControls.removeView(notebookToolbarRow);
                notebookControls.addView(notebookToolbarRow, 0, touchParams());
            }
            notebookToolbarRow.setVisibility(View.VISIBLE);
            ViewParent rewriteParent = rewriteButton.getParent();
            if (rewriteParent instanceof ViewGroup && rewriteParent != notebookToolbarRow) {
                ((ViewGroup) rewriteParent).removeView(rewriteButton);
            }
            if (rewriteButton.getParent() != notebookToolbarRow) {
                notebookToolbarRow.addView(rewriteButton, weightedTouchParams());
            }
            if (notebookPickerButton != null) {
                ViewParent pickerParent = notebookPickerButton.getParent();
                if (pickerParent instanceof ViewGroup && pickerParent != notebookHeaderRow) {
                    ((ViewGroup) pickerParent).removeView(notebookPickerButton);
                }
                if (notebookPickerButton.getParent() != notebookHeaderRow) {
                    notebookHeaderRow.addView(notebookPickerButton, 0, weightedTouchParams());
                }
                ViewParent addParent = addNoteButton.getParent();
                if (addParent instanceof ViewGroup && addParent != notebookHeaderRow) {
                    ((ViewGroup) addParent).removeView(addNoteButton);
                }
                if (addNoteButton.getParent() != notebookHeaderRow) {
                    notebookHeaderRow.addView(addNoteButton, weightedTouchParams());
                }
                addNotebookButton.setVisibility(View.GONE);
            }
        } else {
            if (notebookPickerButton != null && notebookPickerButton.getParent() == notebookHeaderRow) {
                notebookHeaderRow.removeView(notebookPickerButton);
            }
            if (addNoteButton.getParent() == notebookHeaderRow) {
                notebookHeaderRow.removeView(addNoteButton);
            }
            if (timelineParent == notebookToolbarRow) {
                notebookToolbarRow.removeView(notebookTimeline);
                notebookControls.addView(notebookTimeline, 0, new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT));
            }
            notebookToolbarRow.setVisibility(View.GONE);
            if (rewriteButton.getParent() == notebookToolbarRow) {
                notebookToolbarRow.removeView(rewriteButton);
            }
            if (rewriteButton.getParent() != notebookControls) {
                int index = notebookControls.indexOfChild(addNoteButton);
                notebookControls.addView(rewriteButton, index + 1, touchParams());
            } else {
                notebookControls.removeView(rewriteButton);
                int index = notebookControls.indexOfChild(addNoteButton);
                notebookControls.addView(rewriteButton, index + 1, touchParams());
            }
            if (addNoteButton.getParent() == notebookControls) {
                notebookControls.removeView(addNoteButton);
                notebookControls.addView(addNoteButton,
                        notebookControls.indexOfChild(addNotebookButton) + 1, touchParams());
            }
            addNotebookButton.setVisibility(View.VISIBLE);
        }
    }

    private void startNotesSpring(int target, float velocityPxPerSec) {
        notesSpringPos = currentNotesSheetHeight();
        notesSpringVel = velocityPxPerSec;
        notesSpringTarget = target;
        notesSpringLastFrameNs = 0L;
        notesSpringCallback = frameTimeNs -> {
            if (notesSpringCallback == null) return;
            if (notesSpringLastFrameNs == 0L) {
                notesSpringLastFrameNs = frameTimeNs;
                Choreographer.getInstance().postFrameCallback(notesSpringCallback);
                return;
            }
            float dt = (frameTimeNs - notesSpringLastFrameNs) / 1_000_000_000f;
            notesSpringLastFrameNs = frameTimeNs;
            if (dt <= 0f) dt = 1f / 60f;
            if (dt > 0.064f) dt = 0.064f;
            NotesSpring.Step step = NotesSpring.step(
                    notesSpringPos, notesSpringVel, notesSpringTarget, dt);
            notesSpringPos = step.position;
            notesSpringVel = step.velocity;
            int low = notesCollapsedH();
            int high = notesFullH() + dp(NotesSpring.OVERSHOOT_DP);
            int height = Math.round(Math.max(low, Math.min(high, notesSpringPos)));
            applyNotesSheetHeight(height);
            if (step.settled) {
                notesSpringCallback = null;
                applyNotesSheetHeight(Math.round(notesSpringTarget));
                updateNotesTab();
                return;
            }
            Choreographer.getInstance().postFrameCallback(notesSpringCallback);
        };
        Choreographer.getInstance().postFrameCallback(notesSpringCallback);
    }

    private View.OnTouchListener notesSheetTouchListener() {
        return (view, event) -> {
            if (!NotesSheet.available(coverMode)) return false;
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    notesSheetDragging = false;
                    notesSheetDownY = event.getRawY();
                    notesSheetStartHeight = currentNotesSheetHeight();
                    if (notesSheetVelocity != null) notesSheetVelocity.recycle();
                    notesSheetVelocity = VelocityTracker.obtain();
                    notesSheetVelocity.addMovement(event);
                    if (view.getParent() != null) {
                        view.getParent().requestDisallowInterceptTouchEvent(true);
                    }
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (notesSheetVelocity != null) notesSheetVelocity.addMovement(event);
                    float dy = event.getRawY() - notesSheetDownY;
                    if (!notesSheetDragging && Math.abs(dy)
                            > ViewConfiguration.get(this).getScaledTouchSlop()) {
                        notesSheetDragging = true;
                        cancelNotesSheetMotion();
                    }
                    if (notesSheetDragging) {
                        int height = Math.max(notesCollapsedH(), Math.min(notesFullH(),
                                notesSheetStartHeight - Math.round(dy)));
                        applyNotesSheetHeight(height);
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    float velocity = 0f;
                    if (notesSheetVelocity != null) {
                        notesSheetVelocity.addMovement(event);
                        notesSheetVelocity.computeCurrentVelocity(1000);
                        velocity = notesSheetVelocity.getYVelocity();
                        notesSheetVelocity.recycle();
                        notesSheetVelocity = null;
                    }
                    boolean dragged = notesSheetDragging;
                    notesSheetDragging = false;
                    if (!dragged && event.getActionMasked() == MotionEvent.ACTION_UP) {
                        view.performClick();
                    } else if (dragged) {
                        if (event.getActionMasked() == MotionEvent.ACTION_CANCEL) {
                            setNotesSheetState(notesSheetState, true);
                            return true;
                        }
                        int height = currentNotesSheetHeight();
                        NotesSheet.State next = NotesSheet.snap(height,
                                notesCollapsedH(), notesHalfH(), notesFullH(), velocity);
                        setNotesSheetState(next, true, -velocity);
                    }
                    return true;
                default:
                    return false;
            }
        };
    }

    private boolean notesVisible() {
        return NotesSheet.available(coverMode)
                && notesDock != null && notesDock.getVisibility() == View.VISIBLE;
    }

    private boolean notesDropVisible() {
        return notesVisible() && notesDock.isShown();
    }

    private void wireNotesDrag(PaneViews article) {
        View.OnTouchListener listener = notesDragTouchListener(article.pane);
        View[] views = {article.card, article.kicker, article.heading, article.byline,
                article.state, article.speed, article.answer};
        for (View view : views) {
            if (view == null) continue;
            view.setOnTouchListener(listener);
        }
        if (article.heading != null) {
            article.heading.setAccessibilityDelegate(notesAccessibility(article));
        }
    }

    private View.OnTouchListener notesDragTouchListener(String pane) {
        return (view, event) -> {
            if (!NotesDrop.available(notesDropVisible())) return false;
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    cancelPendingNotesDrag();
                    notesDragDownX = event.getRawX();
                    notesDragDownY = event.getRawY();
                    pendingNotesDrag = () -> {
                        pendingNotesDrag = null;
                        if (NotesDrop.available(notesDropVisible())) startNotesDrag(pane, view);
                    };
                    handler.postDelayed(pendingNotesDrag, NotesDrop.LONG_PRESS_MS);
                    return false;
                case MotionEvent.ACTION_MOVE:
                    if (pendingNotesDrag != null && NotesDrop.movedTooFar(
                            event.getRawX() - notesDragDownX,
                            event.getRawY() - notesDragDownY,
                            ViewConfiguration.get(this).getScaledTouchSlop())) {
                        cancelPendingNotesDrag();
                    }
                    return false;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    cancelPendingNotesDrag();
                    return false;
                default:
                    return false;
            }
        };
    }

    private void cancelPendingNotesDrag() {
        if (pendingNotesDrag != null) {
            handler.removeCallbacks(pendingNotesDrag);
            pendingNotesDrag = null;
        }
    }

    private void startNotesDrag(String pane, View origin) {
        PaneViews article = paneViews.get(pane);
        if (article == null || !NotesDrop.available(notesDropVisible())) return;
        origin.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        String block = noteFromArticle(article);
        ClipData clip = ClipData.newPlainText(getString(R.string.save_to_notes), block);
        notesDragActive = true;
        View.DragShadowBuilder shadow = notesDragShadow(article.card);
        if (origin.startDragAndDrop(clip, shadow, block, 0)) {
            suppressArticleClick = pane;
        } else {
            notesDragActive = false;
        }
    }

    private View.DragShadowBuilder notesDragShadow(View card) {
        // An answer card grows with its text. Draw only a bounded preview of its top section.
        int width = NotesDragShadowBounds.pixels(card.getWidth(),
                dp(NotesDragShadowBounds.MAX_WIDTH_DP));
        int height = NotesDragShadowBounds.pixels(card.getHeight(),
                dp(NotesDragShadowBounds.MAX_HEIGHT_DP));
        Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        card.draw(canvas);
        GradientDrawable frame = new GradientDrawable();
        frame.setColor(Color.TRANSPARENT);
        frame.setStroke(Math.max(2, dp(2)), themeColor(R.color.newspaper_ink));
        frame.setBounds(0, 0, width, height);
        frame.draw(canvas);
        return new View.DragShadowBuilder(card) {
            @Override public void onProvideShadowMetrics(Point size, Point touch) {
                size.set(width, height);
                touch.set(width / 2, Math.min(dp(24), height / 2));
            }
            @Override public void onDrawShadow(Canvas shadow) {
                shadow.drawBitmap(bitmap, 0, 0, null);
            }
        };
    }

    private View.OnDragListener notesTargetListener() {
        return (view, event) -> {
            switch (event.getAction()) {
                case DragEvent.ACTION_DRAG_STARTED:
                    boolean accept = NotesDrop.accepts(notesDropVisible(),
                            event.getClipDescription() != null && event.getClipDescription()
                                    .hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN));
                    if (accept) {
                        highlightNotesTarget(true);
                    }
                    return accept;
                case DragEvent.ACTION_DRAG_ENTERED:
                    highlightNotesTarget(true);
                    return true;
                case DragEvent.ACTION_DRAG_LOCATION:
                    return true;
                case DragEvent.ACTION_DRAG_EXITED:
                    highlightNotesTarget(false);
                    return true;
                case DragEvent.ACTION_DROP:
                    highlightNotesTarget(false);
                    CharSequence text = event.getClipData() != null && event.getClipData().getItemCount() > 0
                            ? event.getClipData().getItemAt(0).getText() : null;
                    if (text != null && !TextUtils.isEmpty(text.toString().trim())) {
                        saveAnswerInNotebook(activeNotebookId, text.toString());
                    }
                    notesDragActive = false;
                    return true;
                case DragEvent.ACTION_DRAG_ENDED:
                    highlightNotesTarget(false);
                    notesDragActive = false;
                    return true;
                default:
                    return false;
            }
        };
    }

    private void highlightNotesTarget(boolean on) {
        if (notesTab != null) notesTab.setBackground(landscapeLayout
                ? (on ? panelDrawable(palette.ink()) : null) : folderTabDrawable(on));
        if (notesCard != null) {
            notesCard.setBackground(panelDrawable(on ? palette.ink() : palette.stroke()));
        }
    }

    private boolean canSaveAnswer(PaneViews article) {
        return article != null && notebookStore != null && legacyMigrationComplete
                && !article.rawAnswer.trim().isEmpty();
    }

    private void saveCardToNotes(String pane) {
        PaneViews article = paneViews.get(pane);
        if (!canSaveAnswer(article)) return;
        String text = noteFromArticle(article);
        List<NotebookStore.Notebook> books = notebookStore.notebooks();
        if (books.isEmpty()) return;
        RadioGroup choices = new RadioGroup(this);
        choices.setPadding(dp(16), 0, dp(16), 0);
        String[] selected = {books.get(0).id};
        for (NotebookStore.Notebook book : books) {
            RadioButton option = new RadioButton(this);
            option.setId(View.generateViewId());
            option.setText(book.title);
            option.setMinHeight(dp(48));
            option.setButtonTintList(ColorStateList.valueOf(themeColor(R.color.newspaper_ink)));
            choices.addView(option, new RadioGroup.LayoutParams(-1, -2));
            option.setOnClickListener(view -> selected[0] = book.id);
            if (book.id.equals(activeNotebookId)) {
                selected[0] = book.id;
                choices.check(option.getId());
            }
        }
        if (choices.getCheckedRadioButtonId() == View.NO_ID) {
            choices.check(choices.getChildAt(0).getId());
        }
        ScrollView scroll = new ScrollView(this);
        scroll.addView(choices);
        AlertDialog dialog = showAlert(new AlertDialog.Builder(this, R.style.LinkDialogTheme)
                .setTitle(R.string.save_to_notes)
                .setView(scroll)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.notes_save_action, (ignored, which) ->
                        saveAnswerInNotebook(selected[0], text)));
        stylePrimaryButton(dialog.getButton(AlertDialog.BUTTON_POSITIVE));
    }

    private TextView textNotice;

    private void showTextNotice(Window window, CharSequence message, int duration, boolean error) {
        if (!typography.readerEnabled()) {
            Toast.makeText(this, message, duration).show();
            return;
        }
        View anchor = window == null ? null : window.getDecorView();
        if (anchor == null || !anchor.isAttachedToWindow()) {
            Toast.makeText(this, message, duration).show();
            return;
        }
        if (textNotice != null) detach(textNotice);
        TextView label = bodyText(message.toString());
        label.setPadding(dp(12), dp(8), dp(12), dp(8));
        label.setMaxWidth(Math.max(dp(48), anchor.getWidth() - dp(32)));
        int ink = themeColor(error ? R.color.newspaper_error : R.color.newspaper_ink);
        label.setTextColor(ink);
        label.setBackground(panelDrawable(error ? palette.error() : palette.stroke()));
        readerTextStyle.apply(label);
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        params.bottomMargin = textNoticeBottomInset(anchor) + dp(16);
        textNotice = label;
        window.addContentView(label, params);
        anchor.announceForAccessibility(message);
        android.view.accessibility.AccessibilityManager accessibility =
                getSystemService(android.view.accessibility.AccessibilityManager.class);
        int timeout = duration == Toast.LENGTH_LONG ? 3500 : 2000;
        if (accessibility != null) {
            timeout = accessibility.getRecommendedTimeoutMillis(timeout,
                    android.view.accessibility.AccessibilityManager.FLAG_CONTENT_TEXT);
        }
        handler.postDelayed(() -> {
            detach(label);
            if (textNotice == label) textNotice = null;
        }, timeout);
    }

    private int textNoticeBottomInset(View anchor) {
        WindowInsets insets = anchor.getRootWindowInsets();
        if (Build.VERSION.SDK_INT >= 30 && insets != null) {
            return insets.getInsets(WindowInsets.Type.ime() | WindowInsets.Type.systemBars()).bottom;
        }
        Rect visible = new Rect();
        anchor.getWindowVisibleDisplayFrame(visible);
        int[] location = new int[2];
        anchor.getLocationOnScreen(location);
        return Math.max(0, location[1] + anchor.getHeight() - visible.bottom);
    }

    private void saveAnswerInNotebook(String notebookId, String text) {
        try {
            NotebookStore.Note saved = new NotebookStore.Note(nextNoteId(), notebookId,
                    System.currentTimeMillis(), text, java.util.Collections.emptyList(),
                    java.util.Collections.emptyList());
            notebookStore.upsert(saved);
            indexNoteInTurnMemory(saved);
            renderNotebookList();
            showNotesConfirmation();
            if (articleDialog != null) {
                showTextNotice(articleDialog.getWindow(), getString(R.string.notes_saved),
                        Toast.LENGTH_SHORT, false);
            }
        } catch (IllegalArgumentException failure) {
            showAlert(new AlertDialog.Builder(this, R.style.LinkDialogTheme)
                    .setMessage(R.string.notes_save_answer_failed)
                    .setPositiveButton(R.string.close, null));
        }
    }

    private String noteFromArticle(PaneViews article) {
        String model = article.heading.getText().toString();
        String questionText = latestQuestion;
        JSONObject answer = snapshot == null ? null : answerOf(snapshot, article.pane);
        if (answer != null && !answer.optString("question").isEmpty()) {
            questionText = answer.optString("question");
        }
        String time = DateFormat.getDateTimeInstance(DateFormat.FULL, DateFormat.SHORT)
                .format(new Date());
        return NotesDrop.format(model, typedQuestion(questionText), article.rawAnswer, time);
    }

    private View.AccessibilityDelegate notesAccessibility(PaneViews article) {
        return new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host,
                    AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName(Button.class.getName());
                String model = AnswerActionLabel.target(article.heading.getText());
                String description = getString(R.string.open_answer_description, model);
                CharSequence comparison = article.heading.getContentDescription();
                if (comparison != null && comparison.toString().startsWith(model + ", ")) {
                    description += comparison.subSequence(model.length(), comparison.length());
                } else if (WorkingIndicator.working(article.state.getText())) {
                    description += ", " + WorkingIndicator.spoken(article.state.getText(),
                            article.words);
                }
                info.setContentDescription(description);
                if (canSaveAnswer(article)) {
                    info.addAction(new AccessibilityNodeInfo.AccessibilityAction(
                            AccessibilityNodeInfo.ACTION_LONG_CLICK,
                            getString(R.string.save_to_notes)));
                }
            }

            @Override public boolean performAccessibilityAction(View host, int action, Bundle args) {
                if (action == AccessibilityNodeInfo.ACTION_LONG_CLICK && canSaveAnswer(article)) {
                    saveCardToNotes(article.pane);
                    return true;
                }
                return super.performAccessibilityAction(host, action, args);
            }
        };
    }
}
