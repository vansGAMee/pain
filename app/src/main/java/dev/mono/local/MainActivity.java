package dev.mono.local;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.res.Configuration;
import android.graphics.*;
import android.graphics.drawable.*;
import android.media.audiofx.AudioEffect;
import android.net.Uri;
import android.os.*;
import android.text.*;
import android.util.TypedValue;
import android.view.*;
import android.widget.*;
import androidx.media3.common.*;
import androidx.media3.session.*;
import androidx.media3.session.MediaController;
import com.google.common.util.concurrent.ListenableFuture;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;

@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
public final class MainActivity extends Activity {
  private MonoApp app;
  private MediaController player;
  private ListenableFuture<MediaController> controllerFuture;
  private LinearLayout root, body;
  private DesignScene scene;
  private MobileDock mobileDock;
  private String appearanceKey = "";
  private ScrollView pageScroll;
  private final android.util.SparseIntArray scrollPositions = new android.util.SparseIntArray();
  private Parcelable libraryPosition, pendingLibraryPosition;
  private String savedLibraryKey = "", builtLibraryKey = "";
  private TextView handoffView, recapEntry;
  private Dialog recapDialog;
  private final Runnable recapClock = this::refreshRecapSeason;

  private int insightsPeriod=7,insightsRequest;
  private Repository.Stats insightsSource;
  private ScrollView insightsScroll;
  private InsightsPanel insightsPanel;
  private final android.util.SparseArray<Repository.Stats> insightsCache = new android.util.SparseArray<>();
  private int page = 0;
  private float scale;
  private boolean resumed;
  private final Handler handler = new Handler(Looper.getMainLooper());
  private final Runnable dataListener = this::onData;
  private final List<InstrumentView> plays = new ArrayList<>(), progressViews = new ArrayList<>();
  private final List<View> playButtons = new ArrayList<>();
  private InstrumentView dial, clock, pulse, discovery, repeatView, heartView;
  private TextView message;
  private ImageView playerArt,homeArt;
  private ListView libraryList;
  private LibraryAdapter adapter;
  private String libraryTitle = "";
  private String libraryMode = "Albums", group = "", search = "", sort = "Title";

  private String state(String key,boolean value){return app.prefs.getBoolean(key,value)?"включено":"выключено";}
  private String themeName() {
    return switch(app.prefs.getString("theme","sakura")){case "carbon"->"Карбон";case "dark"->"Графит";case "mist"->"Туман";case "night"->"Ночь";case "sakura"->"Сакура · Ночь";default->"Тёплая бумага";};
  }
  private boolean isRu() {
    return app.prefs.getString("lang", "ru").equals("ru");
  }

  private String localizedLibraryMode() {
    if (!isRu()) return libraryMode;
    switch (libraryMode) {
      case "Albums": return "Альбомы";
      case "Artists": return "Исполнители";
      case "Genres": return "Жанры";
      case "Tracks": return "Все треки";
      case "Years": return "Годы";
      case "Formats": return "Форматы";
      case "Folders": return "Папки";
      case "Composers": return "Композиторы";
      case "Playlists": return "Плейлисты";
      case "Favorites": return "Избранное";
      default: return libraryMode;
    }
  }
  private int libraryGeneration;
  private List<Track> lastTracks;
  private long rangeStart = 0;
  private Repository.Stats detail;
  private List<Lrc.Line> lyrics = List.of();
  private int lastCompanionGeneration=-1;
  private String lyricTrack = "", lyricBody = "";
  private int lyricOffset, lyricIndex = -2;
  private boolean lyricLoading;
  private static final int AUDIO_FILES = 10, LRC_FILE = 11, EXPORT = 12, EXPORT_LRC = 13, WALLPAPER=14;
  private String importLyricTrack = "", exportBody = "";
  private int statsTicks;
  private final Runnable ticker =
      new Runnable() {
        public void run() {
          if (!resumed) return;
          updatePlayback();
          if (page == 7) updateLyrics();
          if (++statsTicks % 60 == 0 && (page == 0 || page == 3 || page == 5)) app.refreshStats();
          handler.postDelayed(this, 250);
        }
      };
  private final Player.Listener playerListener =
      new Player.Listener() {
        @Override
        public void onEvents(Player p, Player.Events events) {
          updatePlayback();
          if (events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION)) {
            bind();
            if (page == 7) loadLyrics();
          }
          if (events.contains(Player.EVENT_PLAYER_ERROR))
            toast("Файл недоступен или формат не поддерживается");
        }
      };

  @Override
  public void onCreate(Bundle saved) {
    app = (MonoApp) getApplication();
    if (CarbonSurface.enabled(this)) setTheme(R.style.CarbonAppTheme);
    else if (isDarkTheme()) setTheme(R.style.DarkAppTheme);
    super.onCreate(saved);
    if (saved != null) page = saved.getInt("page", 0);
    root = new LinearLayout(this);
    root.setOrientation(LinearLayout.VERTICAL);
    root.setGravity(Gravity.CENTER_HORIZONTAL);
    root.setBackgroundColor(paper());
    if((app.prefs.getString("theme","sakura").equals("sakura")||(page==0&&new java.io.File(getFilesDir(),"home-wallpaper.bin").exists()))&&(page!=0||app.prefs.getBoolean("homeWallpaperEnabled",true)))root.setBackground(new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[]{new ColorDrawable(paper()),new SakuraArt(page==0)}));
    setContentView(root);
    androidx.core.view.WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
    root.setOnApplyWindowInsetsListener(
        (v, insets) -> {
          if (Build.VERSION.SDK_INT >= 30) {
            android.graphics.Insets i =
                insets.getInsets(
                    WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            v.setPadding(i.left, i.top, i.right, i.bottom);
          } else
            v.setPadding(
                insets.getSystemWindowInsetLeft(),
                insets.getSystemWindowInsetTop(),
                insets.getSystemWindowInsetRight(),
                insets.getSystemWindowInsetBottom());
          return insets;
        });
    root.post(
        () -> {
          scale = Math.min(root.getWidth() - root.getPaddingLeft() - root.getPaddingRight(), dp(440)) / 390f;

          show(page, false);
          if(getIntent().getBooleanExtra("weeklyReport",false)){getIntent().removeExtra("weeklyReport");weeklyReport();}
        });
    app.listeners.add(dataListener);
    SessionToken token = new SessionToken(this, new ComponentName(this, PlaybackService.class));
    controllerFuture = new MediaController.Builder(this, token).buildAsync();
    controllerFuture.addListener(
        () -> {
          try {
            player = controllerFuture.get();
            player.addListener(playerListener);
            updatePlayback();
            bind();
          } catch (Exception e) {
            toast("Не удалось подключить плеер");
          }
        },
        command -> handler.post(command));
    if (app.hasPermission() && app.prefs.getBoolean("autoScan", true)) app.scan();
    requestRefreshRate();
  }

  @Override protected void onNewIntent(Intent intent){super.onNewIntent(intent);setIntent(intent);if(intent.getBooleanExtra("weeklyReport",false)){intent.removeExtra("weeklyReport");weeklyReport();}}

  @Override
  protected void onResume() {
    super.onResume();
    app.syncServer.start();
    resumed = true;
    refreshRecapSeason();
    handler.removeCallbacks(ticker);
    handler.post(ticker);
    app.refreshStats();
    UpdateChecker.resume(this);
  }

  @Override
  protected void onPause() {
    super.onPause();
    resumed = false;
    handler.removeCallbacks(recapClock);
    updatePlayback();
    handler.removeCallbacks(ticker);
    if (app.service != null) app.service.checkpoint();
  }

  @Override
  protected void onDestroy() {
    if (recapDialog != null) recapDialog.dismiss();
    app.listeners.remove(dataListener);
    handler.removeCallbacksAndMessages(null);
    if (player != null) player.removeListener(playerListener);
    if (controllerFuture != null) MediaController.releaseFuture(controllerFuture);
    super.onDestroy();
  }

  @Override
  public void onConfigurationChanged(Configuration c) {
    super.onConfigurationChanged(c);
    root.post(
        () -> {
          scale = Math.min(root.getWidth() - root.getPaddingLeft() - root.getPaddingRight(), dp(440)) / 390f;
          show(page, false);
        });
  }

  @Override
  public void onSaveInstanceState(Bundle out) {
    super.onSaveInstanceState(out);
    out.putInt("page", page);
  }

  @Override
  public void onBackPressed() {
    if (page == 7) show(1, true);
    else if (page == 5) show(3, true);
    else if (page == 6) show(0, true);
    else if (page == 2 && !group.isEmpty()) {
      group = "";
      show(2, true);
    } else if (page != 0) show(0, true);
    else super.onBackPressed();
  }

  private void requestRefreshRate() {
    if (!app.prefs.getBoolean("highRefresh", true)) return;
    Display display = getWindowManager().getDefaultDisplay();
    Display.Mode current = display.getMode(), best = current;
    for (Display.Mode m : display.getSupportedModes())
      if (m.getPhysicalWidth() == current.getPhysicalWidth()
          && m.getPhysicalHeight() == current.getPhysicalHeight()
          && m.getRefreshRate() > best.getRefreshRate()) best = m;
    WindowManager.LayoutParams p = getWindow().getAttributes();
    p.preferredDisplayModeId = best.getModeId();
    getWindow().setAttributes(p);
  }

  private int dp(float v) {
    return Math.round(v * getResources().getDisplayMetrics().density);
  }

  private int sx(float v) {
    return Math.round(v * scale);
  }

  private boolean isDarkTheme(){String t=app.prefs.getString("theme","sakura");return t.equals("dark")||t.equals("night")||t.equals("sakura")||t.equals("carbon");}

  private int paper() { return new MobilePalette(app).paper; }

  private int ink() { return new MobilePalette(app).ink; }

  private void onData() {
    if(isFinishing())return;
    if(page==3){bindMini();updatePlayback();if(insightsSource!=app.stats)buildInsights();return;}
    if(scene==null)return;
    if(lastCompanionGeneration!=app.companion.generation){lastCompanionGeneration=app.companion.generation;lyricTrack="";}
    bind();
    if (page == 2 && lastTracks != app.tracks) {
      lastTracks = app.tracks;
      rebuildLibrary();
    }
    if (page == 5) loadDetail();
  }

  static Set<String> hidden(int p) {
    Set<String> h = new HashSet<>();
    switch (p) {
      case 0:
        Collections.addAll(h, "3:35", "16:2", "16:3", "16:4", "3:13", "3:14", "3:15", "3:16", "3:17", "3:18");
        break;
      case 1:
        Collections.addAll(
            h, "3:68", "3:67", "3:72", "3:73", "3:74", "3:78", "10:2", "10:3", "16:5", "16:6");
        break;
      case 2:
        Collections.addAll(h, "3:128", "12:13", "12:14");
        break;
      case 3:
        Collections.addAll(
            h, "3:201", "9:51", "9:65", "9:66", "9:67", "9:68", "9:69", "9:70", "9:71");
        for (int i = 12; i <= 35; i++) h.add("9:" + i);
        for (int i = 21; i <= 27; i++) h.add("12:" + i);
        break;
      case 4:
        Collections.addAll(h, "3:235", "3:236", "3:237", "16:10", "16:11");
        break;
      case 5:
        Collections.addAll(h, "9:98", "9:102", "9:106", "9:110");
        break;
      case 6:
        Collections.addAll(h, "22:17", "22:18", "22:21", "22:22", "22:23", "22:24", "22:25", "22:28", "22:29");
        break;
      case 7:
        Collections.addAll(h, "22:61", "22:62", "22:63", "22:71", "22:72", "22:84", "22:85");
        break;
    }
    if(p==0)Collections.addAll(h,"3:31","3:32");
    if(p==2)Collections.addAll(h,"3:124","3:125");
    if(p==3)Collections.addAll(h,"3:197","3:198");
    int navStart = p==0?2:p==2?13:p==3?24:p==4?35:p==5?46:-1;
    if(navStart>=0)for(int i=navStart;i<navStart+11;i++)h.add("13:"+i);
    return h;
  }

  private void show(int next, boolean animate) {
    if (scale <= 0) return;
    if (pageScroll != null) scrollPositions.put(page, pageScroll.getScrollY());
    if (libraryList != null) {
      libraryPosition = libraryList.onSaveInstanceState();
      savedLibraryKey = builtLibraryKey;
    }
    page = next;
    String key = app.prefs.getString("theme", "sakura") + ":" + app.prefs.getString("lang", "ru")
        + ":" + app.prefs.getFloat("textScale", 1) + ":" + scale;
    if (!key.equals(appearanceKey)) {
      appearanceKey = key;
      if (mobileDock != null) root.removeView(mobileDock);
      mobileDock = null;
      insightsScroll = null;
      insightsPanel = null;
      insightsSource = null;
      insightsRequest++;
    }
    detailBars.clear();
    summary = null;
    plays.clear();
    playButtons.clear();
    progressViews.clear();
    dial = clock = pulse = discovery = repeatView = heartView = null;
    scene = null;
    handoffView=null;
    playerArt=homeArt=null;
    libraryList = null;
    message = null;
    pageScroll = null;
    root.setBackgroundColor(paper());
    if((app.prefs.getString("theme","sakura").equals("sakura")||(page==0&&new java.io.File(getFilesDir(),"home-wallpaper.bin").exists()))&&(page!=0||app.prefs.getBoolean("homeWallpaperEnabled",true)))root.setBackground(new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[]{new ColorDrawable(paper()),new SakuraArt(page==0)}));
    getWindow().setStatusBarColor(paper());
    getWindow().setNavigationBarColor(paper());
    getWindow()
        .getDecorView()
        .setSystemUiVisibility(
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                | (isDarkTheme()
                    ? 0
                    : View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                        | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR));
    if (body == null) {
      body = new LinearLayout(this);
      body.setOrientation(LinearLayout.VERTICAL);
      body.setClipChildren(true);
      root.addView(body, new LinearLayout.LayoutParams(sx(390), 0, 1));
    } else {
      body.animate().cancel();
      body.setAlpha(1); body.setTranslationY(0);
      body.removeAllViews();
      body.setLayoutParams(new LinearLayout.LayoutParams(sx(390), 0, 1));
    }
    if (mobileDock == null) {
      mobileDock = new MobileDock(this, app, target -> { if (page != target) show(target, true); },
          () -> { if (current() == null) openLibrary(); else show(1, true); }, this::toggle, this::next);
      root.addView(mobileDock, new LinearLayout.LayoutParams(sx(390), -2));
    }
    mobileDock.select(page);
    mobileDock.setVisibility(page == 0 || page == 2 || page == 3 || page == 4 || page == 5
        ? View.VISIBLE : View.GONE);
    recapEntry = null;
    if (page == 0 || page == 3) addRecapEntry();
    if (page == 2) {
      buildLibrary();
    } else if(page==3){scene=null;buildInsights();
    } else {
      float end = (page == 0 || page == 3) ? 710 : (page == 4 || page == 5) ? 774 : 854;
      ScrollView scroll = new ScrollView(this);
      pageScroll = scroll;
      scroll.setFillViewport(false);
      scroll.setClipToPadding(true);
      scroll.setVerticalScrollBarEnabled(false);
      scene = new DesignScene(this, page, scale, 40, end, hidden(page));
      scroll.addView(scene, new ScrollView.LayoutParams(-1, sx(end - 40)));
      body.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
      restoreScroll(scroll, scrollPositions.get(page, 0));
    }
    setupActions();
    bind();
    updatePlayback();
    if (page == 0 || page == 3 || page == 5) {
      if (app.service != null) app.service.checkpoint();
      app.refreshStats();
    }
    if (page == 7) loadLyrics();
    if (page == 5) loadDetail();
    if (animate && MicroMotion.enabled(body)) {
      // A short opacity transition leaves text, controls and the dock in fixed positions.
      body.setAlpha(.8f);
      body.animate().alpha(1).setDuration(140).setInterpolator(MicroMotion.EASE).start();
    }
  }

  private ImageView cover(DesignScene target,float x,float y,float w,float h,int radius) {
    ImageView image=new ImageView(this);image.setScaleType(ImageView.ScaleType.CENTER_CROP);
    GradientDrawable outline=new GradientDrawable();outline.setColor(Color.TRANSPARENT);outline.setCornerRadius(sx(radius));image.setBackground(outline);image.setClipToOutline(true);
    image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
    target.put(image,x,y,w,h);return image;
  }
  private void restoreScroll(ScrollView scroll, int position) {
    scroll.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
      public boolean onPreDraw() {
        scroll.getViewTreeObserver().removeOnPreDrawListener(this);
        scroll.scrollTo(0, position);
        return true;
      }
    });
  }

  private InstrumentView addPlay(
      DesignScene s, float x, float y, float w, float h, boolean inverse) {
    InstrumentView v = new InstrumentView(this, "play");
    v.ink = CarbonSurface.enabled(this) ? ink() : inverse ? paper() : ink();
    v.setContentDescription("Воспроизвести / пауза");
    s.put(v, x, y, w, h);
    View touch = s.action("Воспроизвести / пауза", x - 10, y - 10, w + 20, h + 20, this::toggle);
    MicroMotion.press(touch, v, .965f);
    v.setFocusable(false);
    v.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
    plays.add(v);
    playButtons.add(touch);
    return v;
  }

  private void setupActions() {
    if (scene == null) return;
    switch (page) {
      case 0:
        handoffView=label(app.prefs.contains("playbackHandoff")?(isRu()?"Продолжить с компьютера  ›":"Continue from computer  ›"):(isRu()?"Инструменты и настройки  ›":"Tools & settings  ›"),14);
        handoffView.setTextColor(new MobilePalette(app).accent);scene.put(handoffView,24,169,342,38);handoffView.setOnClickListener(v->{if(app.prefs.contains("playbackHandoff"))resumeFromPC();else quickTools();});
        homeArt=cover(scene,246,248,96,96,16);
        GradientDrawable coverBG=new GradientDrawable(GradientDrawable.Orientation.TL_BR,new int[]{0xff493469,0xff100d16});coverBG.setCornerRadius(sx(16));homeArt.setBackground(CarbonSurface.enabled(this) ? new CarbonSurface(this,16,true) : coverBG);
        if (!CarbonSurface.enabled(this)) scene.put(new QuietSheen(this),24,214,342,194);
        scene.action("Настройки", 320, 48, 48, 48, this::quickTools);
        TextView gear = label("☷", 23);
        scene.put(gear, 338, 60, 26, 28);
        gear.setOnClickListener(v -> quickTools());
        MicroMotion.press(gear,gear,.97f);
        scene.action(
            "Продолжить слушать",
            24,
            214,
            342,
            194,
            () -> {
              if (current() == null) openLibrary();
              else {
                show(1, true);
                toggleIfPaused();
              }
            });
        scene.action("Статистика за сегодня", 24, 433, 342, 73, () -> show(3, true));
        scene.action(
            "Любимая песня недели",
            24,
            516,
            342,
            124,
            () -> {
              Track t = app.track(app.stats.obsession);
              if (t != null) play(List.of(t), 0);
              else openLibrary();
            });
        message = label("", 12);
        message.setVisibility(View.GONE);
        LinearLayout tools=new LinearLayout(this);String[] names=isRu()?new String[]{"Smart DJ","Звук","Отчёт","Ещё"}:new String[]{"Smart DJ","Sound","Report","More"};Runnable[] actions={this::smartDjMenu,this::equalizer,this::weeklyReport,this::quickTools};
        for(int i=0;i<names.length;i++){final Runnable action=actions[i];TextView button=label(names[i],12);button.setGravity(Gravity.CENTER);button.setMinHeight(dp(44));GradientDrawable bg=new GradientDrawable();bg.setColor(new MobilePalette(app).surface);bg.setCornerRadius(sx(10));button.setBackground(CarbonSurface.enabled(this) ? new CarbonSurface(this,10,false) : bg);LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,-1,1);lp.setMargins(sx(3),0,sx(3),0);tools.addView(button,lp);button.setOnClickListener(v->action.run());}
        scene.put(tools,21,624,348,46);
        break;
      case 1:
        playerArt=cover(scene,151,332,88,88,8);
        scene.action("Назад", 12, 48, 48, 50, this::onBackPressed);
        scene.action("Меню плеера", 320, 48, 58, 48, this::playerMenu);

        repeatView = new InstrumentView(this, "repeat");
        repeatView.ink = ink();
        repeatView.active = player != null && player.getRepeatMode() == Player.REPEAT_MODE_ONE;
        repeatView.setContentDescription("Повтор трека");
        scene.put(repeatView, 20, 658, 36, 36);
        scene.action("Повтор трека", 14, 650, 48, 52, this::toggleRepeat);

        scene.action("Предыдущий трек", 63, 643, 66, 66, this::previous);
        addPlay(scene, 177, 650, 36, 44, true);
        scene.action("Следующий трек", 260, 643, 66, 66, this::next);

        heartView = new InstrumentView(this, "heart");
        heartView.ink = ink();
        Track curT = current();
        heartView.active = curT != null && curT.favorite;
        heartView.setContentDescription("В избранное");
        scene.put(heartView, 334, 658, 36, 36);
        scene.action("В избранное", 328, 650, 48, 52, this::toggleFavoriteCurrent);

        scene.action("Очередь", 12, 748, 176, 55, this::queue);
        scene.action("Караоке", 252, 748, 126, 55, () -> show(7, true));
        InstrumentView seek = new InstrumentView(this, "progress");
        seek.ink = ink();
        seek.seek = f -> seek(f);
        seek.setContentDescription("Позиция воспроизведения");
        scene.put(seek, 24, 575, 342, 42);
        progressViews.add(seek);
        dial = new InstrumentView(this, "dial");
        dial.ink = ink();
        dial.seek = f -> seek(f);
        dial.setContentDescription("Круговая перемотка");
        scene.put(dial, 48, 229, 294, 294);
        break;
      case 3:
        scene.action("Отчёт за неделю", 24, 140, 342, 104, this::weeklyReport);
        TextView weekly=label(isRu()?"Отчёт за неделю  ›":"Weekly report  ›",15);scene.put(weekly,24,102,342,34);weekly.setOnClickListener(v->weeklyReport());
        scene.action("Период и подробности", 24, 270, 342, 434, () -> show(5, true));
        clock = new InstrumentView(this, "clock");
        clock.ink = ink();
        scene.put(clock, 50, 303, 106, 106);
        pulse = new InstrumentView(this, "bars");
        pulse.ink = app.prefs.getString("theme","sakura").equals("sakura")?0xffd5b5f3:ink();
        scene.put(pulse, 198, 672, 148, 32);
        discovery = new InstrumentView(this, "ratio");
        discovery.ink = ink();
        scene.put(discovery, 24, 503, 342, 6);
        break;
      case 4:
        scene.action("Текущее устройство", 24, 224, 342, 136, () -> scanOptions());
        scene.action("Синхронизация", 24, 382, 342, 136, this::syncOptions);
        scene.action("Настройки хранилища", 24, 558, 342, 132, this::scanOptions);
        break;
      case 5:
        scene.action("Назад", 12, 48, 48, 50, this::onBackPressed);
        scene.action("Выбрать период", 222, 92, 152, 52, this::rangeDialog);
        scene.action("Ещё метрики", 24, 670, 342, 90, this::moreStats);
        break;
      case 6:
        scene.action("Назад", 12, 48, 48, 50, this::onBackPressed);
        scene.action(
            "Непрерывное воспроизведение",
            24,
            289,
            342,
            50,
            () ->
                info(
                    "Gapless",
                    "Media3 автоматически воспроизводит альбом без добавленной паузы, если формат и"
                        + " кодек содержат данные для gapless. На этом экране сохранены элементы"
                        + " исходного дизайна."));
        scene.action(
            "Автоэквалайзер",
            24,
            342,
            342,
            59,
            this::equalizer);
        scene.action(
            "Умная громкость",
            24,
            407,
            342,
            48,
            this::equalizer);
        scene.action("Библиотека и теги", 24, 482, 342, 56, this::scanOptions);
        scene.action("Внешний вид", 24, 550, 342, 56, this::appearance);
        scene.action(
            "Тексты и караоке",
            24,
            618,
            342,
            56,
            () -> {
              if (current() != null) show(7, true);
              else
                info(
                    "Караоке",
                    "Выберите песню, затем откройте текст в меню плеера. Можно вставить текст,"
                        + " импортировать .lrc и расставить время строк вручную.");
            });
        scene.action("Устройства", 24, 686, 342, 56, () -> show(4, true));
        scene.action("Расширенные настройки", 24, 752, 342, 65, this::advanced);
        break;
      case 7:
        scene.action("Назад", 12, 48, 48, 50, this::onBackPressed);
        scene.action("Редактировать текст", 218, 106, 148, 44, this::lyricsMenu);
        scene.action("Смещение текста", 24, 157, 342, 52, this::offsetDialog);
        scene.action("Предыдущий трек", 35, 675, 66, 66, this::previous);
        scene.action("Следующий трек", 289, 675, 66, 66, this::next);
        addPlay(scene, 179, 689, 32, 36, true);
        scene.action("Уменьшить текст", 30, 774, 52, 45, () -> lyricSize(-2));
        scene.action("Увеличить текст", 85, 774, 52, 45, () -> lyricSize(2));
        scene.action(
            "Фокус строки",
            155,
            774,
            203,
            45,
            () -> {
              app.prefs
                  .edit()
                  .putBoolean("lineFocus", !app.prefs.getBoolean("lineFocus", true))
                  .apply();
              updateLyrics();
            });
        scene.action("Текст и синхронизация", 24, 233, 342, 405, this::lyricsMenu);
        break;
    }
  }

  private void bindMini() {
    if (mobileDock != null) mobileDock.bind(current());
  }

  private void buildInsights() {
    if (insightsScroll == null) {
      insightsScroll = new ScrollView(this);
      insightsScroll.setVerticalScrollBarEnabled(false);
      insightsScroll.setFillViewport(true);
      insightsPanel = new InsightsPanel(this, app, days -> {
        if (insightsPeriod == days) return;
        insightsPeriod = days;
        insightsSource = null;
        buildInsights();
      }, this::weeklyReport, this::quickTools, id -> {
        Track track = app.track(id); if (track != null) play(List.of(track), 0);
      }, () -> show(5, true));
      insightsScroll.addView(insightsPanel);
    }
    if (insightsScroll.getParent() == null) {
      body.addView(insightsScroll, new LinearLayout.LayoutParams(-1, 0, 1));
      restoreScroll(insightsScroll, scrollPositions.get(3, 0));
    }
    pageScroll = insightsScroll;
    Repository.Stats source = app.stats;
    if (insightsSource == source) return;
    insightsSource = source;
    int request = ++insightsRequest, period = insightsPeriod;
    Repository.Stats cached = insightsCache.get(period);
    insightsPanel.select(period, cached == null);
    if (cached != null) insightsPanel.bind(cached, source);
    app.io.execute(() -> {
      long from = period == 0 ? 0 : LocalDate.now().minusDays(period - 1)
          .atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli();
      Repository.Stats stats = period == 0 ? source : app.repo.stats(from);
      app.main.post(() -> {
        if (request != insightsRequest || isFinishing() || isDestroyed()) return;
        insightsCache.put(period, stats);
        // Update existing controls. The scroll container and dock are never detached.
        int scroll = insightsScroll.getScrollY();
        insightsPanel.select(period, false);
        insightsPanel.bind(stats, source);
        if (page == 3) restoreScroll(insightsScroll, scroll);
      });
    });
  }
  private void bind() {
    bindMini();
    if(handoffView!=null)handoffView.setText(app.prefs.contains("playbackHandoff")?(isRu()?"Продолжить с компьютера  ›":"Continue from computer  ›"):(isRu()?"Инструменты и настройки  ›":"Tools & settings  ›"));
    if (scene == null) return;
    Repository.Stats s = app.stats;
    if(isRu()) {
      scene.text("3:19","Сегодня");scene.text("3:23","На повторе");
      scene.text("3:28","до конца");scene.bounds("3:28",271,592,76,18);
      scene.text("3:68","");
    }
    Track t = current();
    if(playerArt!=null)Art.load(this,playerArt,t,false);
    if(homeArt!=null)Art.load(this,homeArt,t,true);
    String title = t == null ? (isRu() ? "Выберите музыку" : "Choose music") : t.title,
        artist = t == null ? (isRu() ? "Локальная библиотека" : "Local library") : t.artist;
    switch (page) {
      case 0:
        scene.text("3:6", "PAIN / LOCAL");
        int hour = LocalTime.now().getHour();
        if (isRu()) {
          String greet =
              hour < 6
                  ? "Доброй\nночи."
                  : hour < 12 ? "Доброе\nутро." : hour < 18 ? "Добрый\nдень." : "Добрый\nвечер.";
          scene.text("3:7", greet);
          scene.text("3:8", "");
          scene.text("3:10", "ПРОДОЛЖИТЬ");
          scene.text("3:11", t == null ? "Ваша\nмузыка" : t.title);
          scene.bounds("3:11", 42, 260, 181, 66);
          scene.text("3:12", t==null?(isRu()?"Открыть библиотеку":"Open library"):artist);
          scene.bounds("3:12", 42, 331, 175, 24);
          scene.text("12:3", "ЛОКАЛЬНО  •  " + app.tracks.size() + " ТРЕКОВ");
          scene.bounds("12:3", 42, 375, 230, 14);
          scene.text("3:20", Repository.formatTime(s.today));
          scene.bounds("3:20", 24, 463, 120, 38);
          scene.text("3:21", "Треков: " + s.todayTracks);
          scene.bounds("3:21", 145, 473, 125, 20);
          Track obsession = app.track(s.obsession);
          scene.text("3:24", obsession == null ? "Твой следующий трек" : obsession.title);
          scene.size("3:24", obsession == null ? 18 : 22);
          scene.bounds("3:24", 42, 560, 217, 36);
          scene.text("3:25", s.counts.getOrDefault(s.obsession, 0L) + " прослушиваний · всё время");
          scene.bounds("3:25", 42, 596, 215, 20);
          scene.text("3:27", percent(s.completed, s.completed + s.early + s.other));
          scene.bounds("3:27", 271, 556, 67, 36);
        } else {
          String greet =
              hour < 6
                  ? "Good\nnight."
                  : hour < 12 ? "Good\nmorning." : hour < 18 ? "Good\nafternoon." : "Good\nevening.";
          scene.text("3:7", greet);scene.text("3:8", "");
          scene.text("3:11", t == null ? "Your\nmusic" : t.title);
          scene.bounds("3:11", 42, 260, 181, 66);
          scene.text("3:12", t==null?(isRu()?"Открыть библиотеку":"Open library"):artist);
          scene.bounds("3:12", 42, 331, 175, 24);
          scene.text("12:3", "LOCAL  •  " + app.tracks.size() + " TRACKS");
          scene.bounds("12:3", 42, 375, 230, 14);
          scene.text("3:20", Repository.formatTime(s.today));
          scene.bounds("3:20", 24, 463, 120, 38);
          scene.text("3:21", "Треков: " + s.todayTracks);
          scene.bounds("3:21", 145, 473, 125, 20);
          Track obsession = app.track(s.obsession);
          scene.text("3:24", obsession == null ? "Your next favorite" : obsession.title);
          scene.size("3:24", obsession == null ? 20 : 24);
          scene.bounds("3:24", 42, 560, 217, 32);
          scene.text("3:25", s.counts.getOrDefault(s.obsession, 0L) + " plays · all time");
          scene.bounds("3:25", 42, 592, 215, 20);
          scene.text("3:27", percent(s.completed, s.completed + s.early + s.other));
          scene.bounds("3:27", 271, 556, 67, 36);
        }
        if (message != null)
          message.setText(
              app.scanning
                  ? (isRu() ? app.scanMessage : "Сканирование…")
                  : s.insight);
        break;
      case 1:
        if (repeatView != null && player != null) {
          repeatView.active = player.getRepeatMode() == Player.REPEAT_MODE_ONE;
          repeatView.invalidate();
        }
        if (heartView != null) {
          heartView.active = t != null && t.favorite;
          heartView.invalidate();
        }
        TextView titleView = scene.texts.get("3:51");
        if (titleView != null) {
          titleView.setSingleLine(true);
          titleView.setEllipsize(TextUtils.TruncateAt.MARQUEE);
          titleView.setSelected(true);
          titleView.setMarqueeRepeatLimit(-1);
          titleView.setHorizontalFadingEdgeEnabled(true);
          titleView.setFadingEdgeLength(dp(12));
        }
        scene.text("3:50", artist);
        scene.bounds("3:50", 24, 112, 342, 18);
        scene.text("3:51", title);
        scene.bounds("3:51", 24, 134, 342, 51);
        scene.size("3:51", title.length() > 30 ? 24 : title.length() > 20 ? 28 : 36);
        scene.text("3:52", t == null ? (isRu() ? "Добавьте музыку" : "Add music to begin") : t.album);
        scene.bounds("3:52", 24, 182, 342, 30);
        scene.text("3:82", (isRu() ? "Текст  ·  " : "Lyrics  ·  ") + (t == null ? (isRu() ? "локально" : "local") : format(t)));
        scene.bounds("3:82", 252, 770, 124, 20);
        break;
      case 2:
        if (isRu()) {
          scene.text("3:87", "БИБЛИОТЕКА");
          scene.bounds("3:87", 24, 60, 200, 24);
          scene.text("3:90", "Сортировка");
          scene.bounds("3:90", 274, 87, 96, 24);
        } else {
          scene.text("3:87", "LIBRARY");
          scene.bounds("3:87", 24, 60, 200, 24);
          scene.text("3:90", "Sort  ↕");
          scene.bounds("3:90", 280, 87, 90, 24);
        }
        scene.text("3:88", group.isEmpty() ? localizedLibraryMode() : libraryTitle);
        scene.size("3:88", (group.isEmpty() ? localizedLibraryMode() : libraryTitle).length() > 20 ? 22 : 34);
        scene.bounds("3:88", 24, 87, 192, 45);
        if (summary != null) {
          long bytes = 0;
          for (Track tr : app.tracks) bytes += tr.bytes;
          if (isRu()) {
            summary.text("3:119", "ОБЪЁМ БИБЛИОТЕКИ");
            summary.bounds("3:119", 42, 630, 220, 18);
          } else {
            summary.text("3:119", "LIBRARY SIZE");
            summary.bounds("3:119", 42, 630, 200, 18);
          }
          summary.text("3:120", app.tracks.size() + (isRu() ? " треков" : " треков"));
          summary.bounds("3:120", 42, 651, 218, 30);
          summary.text("3:121", String.format(Locale.ROOT, "%.1f ГБ", bytes / 1e9));
          summary.bounds("3:121", 267, 654, 85, 25);
        }
        break;
      case 3:
        scene.text("3:142", isRu()?"Инсайты / всё время":"Insights / all time");
        scene.text("9:3", "" + (s.heard / 60000));
        scene.bounds("9:3", 42, 157, 190, 50);
        scene.text("9:5", s.sessionCount + " сессий");
        scene.bounds("9:5", 238, 166, 115, 19);
        scene.text("9:6", s.unique + " треков");
        scene.bounds("9:6", 238, 190, 115, 18);
        scene.text("9:36", s.peak < 0 ? "—" : String.format(Locale.ROOT, "%02d:00", s.peak));
        scene.text("9:40", "" + s.streak);
        scene.text("9:44", s.longestStreak + " дней");
        scene.bounds("9:44", 293, 390, 61, 18);
        scene.text("9:46", percent(s.newPlays, s.qualified));
        scene.text("9:48", percent(s.qualified - s.newPlays, s.qualified));
        long ended = s.completed + s.early + s.other;
        scene.text("9:54", percent(s.completed, ended));
        scene.text("9:56", percent(s.early, ended));
        scene.text("9:58", percent(s.replayed, s.qualified));
        scene.text("9:60", percent(s.other, ended));
        Track obsession2 = app.track(s.obsession);
        scene.text("9:63", obsession2 == null ? "Пока нет прослушиваний" : obsession2.title);
        scene.bounds("9:63", 24, 668, 169, 30);
        scene.size("9:63", 18);
        scene.text("9:64", s.counts.getOrDefault(s.obsession, 0L) + " прослушиваний");
        scene.bounds("9:64", 24, 693, 173, 16);
        if (discovery != null) {
          discovery.progress = s.qualified > 0 ? (float) s.newPlays / s.qualified : 0;
          discovery.invalidate();
        }
        if (clock != null) {
          clock.values = s.hours;
          clock.invalidate();
        }
        if (pulse != null) {
          pulse.values = s.week;
          pulse.invalidate();
        }
        break;
      case 4:
        scene.text("3:216", isRu() ? "Твоя музыка,\nрядом." : "Your music,\nclose.");
        scene.text("3:220", isRu() ? "На этом телефоне" : "On this phone");
        scene.bounds("3:220", 76, 239, 260, 22);
        scene.text(
            "3:221",
            isRu()
                ? (app.tracks.size() + " треков в библиотеке")
                : (app.tracks.size() + " tracks in library"));
        scene.bounds("3:221", 76, 263, 263, 22);
        scene.text(
            "3:222",
            app.scanning
                ? (isRu() ? "Сканирование…" : "Scanning…")
                : (isRu() ? "Хранится на устройстве" : "Stored on device"));
        scene.bounds("3:222", 76, 286, 265, 20);
        scene.text("3:224", isRu() ? "Сканировать" : "Scan");
        scene.bounds("3:224", 94, 323, 140, 18);
        scene.text("3:227", "WINDOWS & DESKTOP");
        scene.bounds("3:227", 76, 397, 252, 20);
        String syncIp = app.syncServer != null ? app.syncServer.getLocalIp() : "127.0.0.1";
        scene.text(
            "3:228",
            isRu()
                ? ("Сервер: " + syncIp + ":8865")
                : ("Server: " + syncIp + ":8865"));
        scene.bounds("3:228", 76, 421, 270, 24);
        scene.text("3:229", isRu() ? "Wi-Fi · автопоиск" : "Wi-Fi · auto-discover");
        scene.bounds("3:229", 76, 444, 252, 18);
        scene.text("3:231", isRu() ? "Синхронизация" : "Sync");
        scene.bounds("3:231", 88, 481, 140, 18);
        long b = 0;
        for (Track tr : app.tracks) b += tr.bytes;
        scene.text(
            "3:233",
            String.format(Locale.ROOT, "%.1f " + (isRu() ? "ГБ" : "GB"), b / 1e9));
        scene.bounds("3:233", 24, 584, 135, 40);
        scene.text("3:234", isRu() ? "на телефоне" : "on phone");
        scene.bounds("3:234", 165, 592, 190, 24);
        scene.text(
            "3:238",
            isRu()
                ? "Оригиналы хранятся на телефоне. Синхронизируйте библиотеку и статистику с Windows."
                : "Audio stored on phone. Sync library and listening stats with Windows companion.");
        scene.bounds("3:238", 24, 647, 342, 50);
        break;
      case 6:
        if (isRu()) {
          scene.text("22:7", "НАСТРОЙКИ");
          scene.bounds("22:7", 58, 62, 280, 24);
          scene.text("22:8", "Настройка плеера.");
          scene.bounds("22:8", 58, 88, 300, 36);
          scene.text("22:9", "Простота сверху. Глубина внутри.");
          scene.bounds("22:9", 58, 130, 310, 24);
          scene.text("22:11", "ВОСПРОИЗВЕДЕНИЕ");
          scene.bounds("22:11", 42, 198, 280, 20);
          scene.text("22:12", "Ощущение");
          scene.bounds("22:12", 42, 222, 280, 28);
          scene.text("22:13", "Точный контроль без изменения файлов.");
          scene.bounds("22:13", 42, 251, 310, 24);
          scene.text("22:15", "Бесшовный звук");
          scene.bounds("22:15", 42, 299, 250, 20);
          scene.text("22:16", "Плавный переход между треками альбома");
          scene.bounds("22:16", 42, 319, 270, 20);
          scene.text("22:19", "Автоэквалайзер");
          scene.bounds("22:19", 42, 350, 220, 20);
          scene.text("22:20", app.prefs.getBoolean("autoEq",false)?"Вкл.":"Выкл.");
          scene.bounds("22:20", 270, 350, 90, 24);
          scene.text("22:24", "");
          scene.text("22:25", "");
          scene.bounds("22:25", 270, 391, 80, 16);
          scene.text("22:26", "Умная громкость");
          scene.bounds("22:26", 42, 413, 220, 20);
          scene.text("22:27", "Выравнивание треков: "+state("smartVolume",false));
          scene.bounds("22:27", 42, 433, 270, 20);
          scene.text("22:31", "БИБЛИОТЕКА И ТЕГИ");
          scene.bounds("22:31", 42, 494, 280, 20);
          scene.text("22:32", app.tracks.size() + " треков · теги в приоритете");
          scene.bounds("22:32", 42, 511, 270, 20);
          scene.text("22:35", "ВНЕШНИЙ ВИД И ЯЗЫК");
          scene.bounds("22:35", 42, 562, 280, 20);
          scene.text(
              "22:36",
              themeName()
                  + ", рельеф "
                  + app.prefs.getInt("depth", 72)
                  + "%");
          scene.bounds("22:36", 42, 579, 285, 20);
          scene.text("22:39", "ТЕКСТЫ ПЕСЕН");
          scene.bounds("22:39", 42, 630, 280, 20);
          scene.text("22:40", "Ваш текст и LRC на устройстве");
          scene.bounds("22:40", 42, 647, 270, 20);
          scene.text("22:43", "УСТРОЙСТВА И СИНХРОНИЗАЦИЯ");
          scene.bounds("22:43", 42, 698, 280, 20);
          scene.text("22:44", "ПК и телефон в одной сети Wi-Fi");
          scene.bounds("22:44", 42, 715, 285, 20);
          scene.text("22:46", "ДОПОЛНИТЕЛЬНО");
          scene.bounds("22:46", 24, 760, 280, 20);
          scene.text("22:47", "Звук, история и экспорт данных");
          scene.bounds("22:47", 24, 779, 320, 20);
        } else {
          scene.text("22:7", "SETTINGS");
          scene.bounds("22:7", 58, 62, 280, 24);
          scene.text("22:8", "Tune the machine.");
          scene.bounds("22:8", 58, 88, 300, 36);
          scene.text("22:9", "Simple on top. Deep when you want it.");
          scene.bounds("22:9", 58, 130, 310, 24);
          scene.text("22:11", "PLAYBACK");
          scene.bounds("22:11", 42, 198, 280, 20);
          scene.text("22:12", "Feel");
          scene.bounds("22:12", 42, 222, 280, 28);
          scene.text("22:13", "Fine control without touching the file.");
          scene.bounds("22:13", 42, 251, 310, 24);
          scene.text("22:15", "Gapless playback");
          scene.bounds("22:15", 42, 299, 250, 20);
          scene.text("22:16", "Seamless album transitions");
          scene.bounds("22:16", 42, 319, 270, 20);
          scene.text("22:19", "Automatic EQ");
          scene.bounds("22:19", 42, 350, 220, 20);
          scene.text("22:20", app.prefs.getBoolean("autoEq",false)?"On":"Off");
          scene.bounds("22:20", 280, 350, 76, 24);
          scene.text("22:24", "");
          scene.text("22:25", "");
          scene.bounds("22:25", 294, 391, 59, 16);
          scene.text("22:26", "Smart volume");
          scene.bounds("22:26", 42, 413, 220, 20);
          scene.text("22:27", app.prefs.getBoolean("smartVolume",false)?"Automatic level matching on":"Automatic level matching off");
          scene.bounds("22:27", 42, 433, 270, 20);
          scene.text("22:31", "LIBRARY & TAGS");
          scene.bounds("22:31", 42, 494, 280, 20);
          scene.text("22:32", app.tracks.size() + " tracks · tags first");
          scene.bounds("22:32", 42, 511, 270, 20);
          scene.text("22:35", "APPEARANCE & LANGUAGE");
          scene.bounds("22:35", 42, 562, 280, 20);
          scene.text(
              "22:36",
              app.prefs.getString("theme", "sakura")
                  + " · Language: English · depth "
                  + app.prefs.getInt("depth", 72)
                  + "%");
          scene.bounds("22:36", 42, 579, 285, 20);
          scene.text("22:39", "LYRICS & KARAOKE");
          scene.bounds("22:39", 42, 630, 280, 20);
          scene.text("22:40", "Your text / .LRC · local only");
          scene.bounds("22:40", 42, 647, 270, 20);
          scene.text("22:43", "DEVICES & SYNC");
          scene.bounds("22:43", 42, 698, 280, 20);
          scene.text("22:44", "PC and phone on the same Wi-Fi");
          scene.bounds("22:44", 42, 715, 285, 20);
          scene.text("22:46", "ADVANCED");
          scene.bounds("22:46", 24, 760, 280, 20);
          scene.text("22:47", "Decoder · cache · audio output · history");
          scene.bounds("22:47", 24, 779, 320, 20);
        }
        TextView on = label(isRu()?"Вкл.":"Включено", 12);
        if (scene.findViewWithTag("gapless") == null) {
          on.setTag("gapless");
          scene.put(on, 313, 302, 40, 26);
        }
        break;
      case 7:
        scene.text("22:55", title);
        scene.bounds("22:55", 58, 84, 308, 38);
        scene.size("22:55", title.length() > 23 ? 22 : 28);
        scene.text("22:56", artist);
        scene.bounds("22:56", 58, 120, 155, 20);
        scene.text("22:57", "Текст и LRC");
        scene.bounds("22:57", 232, 124, 130, 18);
        break;
    }
  }

  private static String percent(long n, long total) {
    return total <= 0 ? "—" : Math.round(n * 100d / total) + "%";
  }

  private static String format(Track t) {
    String m = t.mime.toUpperCase(Locale.ROOT);
    return m.contains("FLAC")
        ? "FLAC"
        : m.contains("MPEG")
            ? "MP3"
            : m.contains("OGG") ? "OGG" : m.contains("MP4") ? "M4A" : "AUDIO";
  }

  private Track current() {
    if (player == null || player.getCurrentMediaItem() == null) return null;
    return app.track(player.getCurrentMediaItem().mediaId);
  }

  private void openLibrary() {
    group = "";
    show(2, true);
    if (app.tracks.isEmpty()) scanOptions();
  }

  private void play(List<Track> tracks, int index) {
    if (player == null) {
      toast("Плеер подключается…");
      return;
    }
    if (tracks.isEmpty()) return;
    List<MediaItem> items = new ArrayList<>();
    for (Track t : tracks) items.add(t.mediaItem());
    if(app.service!=null)app.service.setScope(tracks);
    player.setMediaItems(items, index, 0);
    player.prepare();
    player.play();
    bind();
  }

  private void toggle() {
    if (player == null) return;
    if (player.getCurrentMediaItem() == null) {
      if (!app.tracks.isEmpty()) play(app.tracks, 0);
      else openLibrary();
      return;
    }
    if (PlaybackUiState.showsPause(player)) player.pause();
    else {
      if (player.getPlaybackState() == Player.STATE_ENDED) player.seekTo(0);
      player.prepare();
      player.play();
    }
  }

  private void toggleIfPaused() {
    if (player != null && !PlaybackUiState.showsPause(player)) toggle();
  }

  private void previous() {
    if (player != null) {
      if (player.getCurrentPosition() > 3000) player.seekTo(0);
      else player.seekToPreviousMediaItem();
    }
  }

  private void next() {
    if (player != null && player.hasNextMediaItem()) player.seekToNextMediaItem();
    else toast("Конец очереди");
  }

  private void toggleRepeat() {
    if (player == null) return;
    int cur = player.getRepeatMode();
    int next = cur == Player.REPEAT_MODE_ONE ? Player.REPEAT_MODE_OFF : Player.REPEAT_MODE_ONE;
    player.setRepeatMode(next);
    if (repeatView != null) {
      repeatView.active = next == Player.REPEAT_MODE_ONE;
      repeatView.invalidate();
    }
    toast(next == Player.REPEAT_MODE_ONE ? (isRu() ? "Повтор трека включён" : "Repeat one on") : (isRu() ? "Повтор выключен" : "Repeat off"));
  }

  private void toggleFavoriteCurrent() {
    Track t = current();
    if (t == null) {
      toast(isRu() ? "Выберите трек для избранного" : "Select a track to add to favorites");
      return;
    }
    favorite(t);
    if (heartView != null) {
      heartView.active = t.favorite;
      heartView.invalidate();
    }
  }

  private void seek(double fraction) {
    if (player != null && player.getDuration() > 0)
      player.seekTo((long) (player.getDuration() * fraction));
  }

  private static String time(long ms) {
    if (ms < 0) return "00:00";
    return String.format(Locale.ROOT, "%02d:%02d", ms / 60000, ms / 1000 % 60);
  }

  private void updatePlayback() {
    boolean pause = PlaybackUiState.showsPause(player);
    if (mobileDock != null) mobileDock.playback(pause);
    boolean active = player != null && player.isPlaying();
    for (InstrumentView p : plays) {
      p.setPlaying(pause);
    }
    for (View button : playButtons)
      button.setContentDescription(pause ? (isRu() ? "Пауза" : "Pause") : (isRu() ? "Воспроизвести" : "Play"));
    long pos = player == null ? 0 : player.getCurrentPosition(),
        duration = player == null ? 0 : player.getDuration();
    float progress = duration > 0 ? (float) pos / duration : 0;
    for (InstrumentView v : progressViews)
      v.playback(
          progress,
          duration,
          active,
          app.prefs.getBoolean("motion", true) && resumed,
          player == null ? 1 : player.getPlaybackParameters().speed);
    if (dial != null)
      dial.playback(
          progress,
          duration,
          active,
          app.prefs.getBoolean("discMotion", true)
              && app.prefs.getBoolean("motion", true)
              && resumed,
          player == null ? 1 : player.getPlaybackParameters().speed);
    if (scene == null) return;
    if (page == 1) {
      scene.text("3:70", time(pos));
      scene.text("3:71", time(duration));
      scene.text("3:81", (isRu()?"Очередь: ":"Queue: ") + (player == null ? 0 : player.getMediaItemCount()));
      scene.bounds("3:81", 24, 770, 190, 22);
    }
    if (page == 7) {
      scene.text("22:88", time(pos));
      scene.text("22:89", time(duration));
    }
  }

  private TextView label(String text, float size) {
    TextView t = new TextView(this);
    t.setText(text);
    t.setTextColor(ink());
    t.setTextSize(
        TypedValue.COMPLEX_UNIT_PX,
        (scale > 0 ? scale : getResources().getDisplayMetrics().density) * size);
    t.setTypeface(DesignScene.font(this));
    t.setIncludeFontPadding(false);
    return t;
  }

  private void toast(String msg) {
    Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
  }

  private void info(String title, String text) {
    new AlertDialog.Builder(this)
        .setTitle(title)
        .setMessage(text)
        .setPositiveButton("OK", null)
        .show();
  }

  private DesignScene summary;
  private TextView libraryStatus;
  private List<Entry> entries = List.of();
  private List<Track> visibleTracks = List.of();

  private static final class Entry {
    String title, subtitle, meta, key;
    List<Track> tracks;
    boolean leaf;
    long playlist = -1;

    Entry(
        String title, String subtitle, String meta, String key, List<Track> tracks, boolean leaf) {
      this.title = title;
      this.subtitle = subtitle;
      this.meta = meta;
      this.key = key;
      this.tracks = tracks;
      this.leaf = leaf;
    }
  }

  private String libraryViewKey() { return libraryMode + ":" + group + ":" + search + ":" + sort; }

  private void buildLibrary() {
    builtLibraryKey = libraryViewKey();
    pendingLibraryPosition = builtLibraryKey.equals(savedLibraryKey) ? libraryPosition : null;
    scene = new DesignScene(this, 2, scale, 40, 140, Set.of("12:13","12:14"));
    body.addView(scene, new LinearLayout.LayoutParams(-1, sx(100)));
    scene.action("Сортировка", 269, 70, 104, 50, this::sortDialog);
    IconView searchIcon = new IconView(this,"search",ink());
    searchIcon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
    scene.put(searchIcon,222,68,48,48);
    scene.action("Поиск", 222, 68, 48, 48, this::searchDialog);
    scene.action("Раздел библиотеки", 20, 83, 192, 49, this::modeDialog);
    LinearLayout bar = new LinearLayout(this);
    bar.setPadding(sx(24), 0, sx(24), sx(8));
    bar.setGravity(Gravity.CENTER_VERTICAL);
    String modeText =
        group.isEmpty()
            ? (isRu() ? "Разделы библиотеки" : "Albums · Tracks · More")
            : (isRu() ? "‹  Все " : "‹  All ") + libraryMode;
    TextView modes = label(modeText, 12);
    modes.setPadding(0, sx(9), 0, sx(9));
    modes.setOnClickListener(
        v -> {
          if (group.isEmpty()) modeDialog();
          else {
            group = "";
            rebuildLibrary();
            bind();
          }
        });
    MicroMotion.press(modes,modes,.985f);
    bar.addView(modes, new LinearLayout.LayoutParams(0, sx(40), 1));
    TextView add = label(isRu() ? "Добавить музыку" : "Add music", 12);
    add.setPadding(sx(8), sx(9), 0, sx(9));
    add.setOnClickListener(v -> scanOptions());
    MicroMotion.press(add,add,.985f);
    bar.addView(add);
    body.addView(bar);
    FrameLayout frame = new FrameLayout(this);
    libraryList = new ListView(this);
    libraryList.setDivider(null);
    libraryList.setClipToPadding(false);
    libraryList.setPadding(sx(24), 0, sx(24), sx(8));
    libraryList.setVerticalScrollBarEnabled(false);
    adapter = new LibraryAdapter();
    libraryList.setAdapter(adapter);
    frame.addView(libraryList, new FrameLayout.LayoutParams(-1, -1));
    libraryStatus = label("", 16);
    libraryStatus.setGravity(Gravity.CENTER);
    libraryStatus.setPadding(sx(28), sx(16), sx(28), sx(16));
    frame.addView(libraryStatus, new FrameLayout.LayoutParams(-1, -1));
    libraryList.setEmptyView(libraryStatus);
    body.addView(frame, new LinearLayout.LayoutParams(-1, 0, 1));
    libraryList.setOnItemClickListener(
        (p, v, pos, id) -> {
          Entry e = entries.get(pos);
          if (e.leaf) {
            play(visibleTracks, visibleTracks.indexOf(e.tracks.get(0)));
          } else {
            group = e.key;
            libraryTitle = e.title;
            rebuildLibrary();
            bind();
          }
        });
    libraryList.setOnItemLongClickListener(
        (p, v, pos, id) -> {
          entryMenu(entries.get(pos));
          return true;
        });
    summary = new DesignScene(this, 2, scale, 602, 704, Set.of());
    body.addView(summary, new LinearLayout.LayoutParams(-1, sx(102)));
    summary.action("Сканирование и папки", 24, 612, 342, 78, this::scanOptions);
    lastTracks = app.tracks;
    rebuildLibrary();
  }

  private static final String EN_KB = "`1234567890-=qwertyuiop[]\\asdfghjkl;'zxcvbnm,./~@#$%^&*()_+QWERTYUIOP{}|ASDFGHJKL:\"ZXCVBNM<>?";
  private static final String RU_KB = "ё1234567890-=йцукенгшщзхъ\\фывапролджэячсмитьбю.Ё\"№;%:?*()_+ЙЦУКЕНГШЩЗХЪ/ФЫВАПРОЛДЖЭЯЧСМИТЬБЮ,";

  private static String switchLayout(String s) {
    if (s == null) return "";
    StringBuilder sb = new StringBuilder();
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      int idxEn = EN_KB.indexOf(c);
      if (idxEn >= 0 && idxEn < RU_KB.length()) {
        sb.append(RU_KB.charAt(idxEn));
        continue;
      }
      int idxRu = RU_KB.indexOf(c);
      if (idxRu >= 0 && idxRu < EN_KB.length()) {
        sb.append(EN_KB.charAt(idxRu));
        continue;
      }
      sb.append(c);
    }
    return sb.toString();
  }

  private static String normalizeQuery(String s) {
    if (s == null) return "";
    return s.toLowerCase(Locale.ROOT)
        .replace('ё', 'е')
        .replaceAll("[\\p{Punct}\\s]+", " ")
        .trim();
  }

  private static int matchScore(Track t, String query) {
    if (query == null || query.isBlank()) return 0;
    String qNorm = normalizeQuery(query);
    String qAlt = normalizeQuery(switchLayout(query));
    String titleNorm = normalizeQuery(t.title);
    String artistNorm = normalizeQuery(t.artist);
    String albumNorm = normalizeQuery(t.album);
    String folderNorm = normalizeQuery(t.folder);
    String fullNorm = titleNorm + " " + artistNorm + " " + albumNorm + " " + folderNorm;

    String[] tokens = qNorm.split(" ");
    String[] altTokens = qAlt.split(" ");
    boolean allMatched = true;
    for (int i = 0; i < tokens.length; i++) {
      String tok = tokens[i];
      String altTok = i < altTokens.length ? altTokens[i] : "";
      boolean hit = (!tok.isEmpty() && fullNorm.contains(tok))
                 || (!altTok.isEmpty() && fullNorm.contains(altTok));
      if (!hit) {
        allMatched = false;
        break;
      }
    }
    if (!allMatched) return -1;

    int score = 10;
    if (titleNorm.equals(qNorm) || titleNorm.equals(qAlt)) score += 120;
    else if (titleNorm.startsWith(qNorm) || titleNorm.startsWith(qAlt)) score += 70;
    else if (titleNorm.contains(qNorm) || titleNorm.contains(qAlt)) score += 40;

    if (artistNorm.equals(qNorm) || artistNorm.equals(qAlt)) score += 50;
    else if (artistNorm.startsWith(qNorm) || artistNorm.startsWith(qAlt)) score += 30;
    else if (artistNorm.contains(qNorm) || artistNorm.contains(qAlt)) score += 20;

    if (albumNorm.contains(qNorm) || albumNorm.contains(qAlt)) score += 10;
    return score;
  }

  private void rebuildLibrary() {
    if (page != 2 || adapter == null) return;
    int generation = ++libraryGeneration;
    String mode = libraryMode, filter = group, ordering = sort;
    List<Track> all = app.tracks;
    boolean hasSearch = !search.trim().isEmpty();
    libraryStatus.setText(
        app.scanning
            ? (isRu() ? "Сканирование музыки…" : "Scanning your music…")
            : (isRu()
                ? "В библиотеке пока нет музыки"
                : "В библиотеке пока нет музыки"));
    app.io.execute(
        () -> {
          List<Track> selected = new ArrayList<>();
          Map<Long, String> playlists = app.repo.playlists();
          Set<String> playlistTracks =
              mode.equals("Playlists") && !filter.isEmpty()
                  ? new HashSet<>(app.repo.playlist(Long.parseLong(filter)))
                  : Set.of();
          for (Track t : all) {
            if (hasSearch && matchScore(t, search) < 0) continue;
            if (mode.equals("Favorites") && !t.favorite) continue;
            if (!filter.isEmpty()
                && !(mode.equals("Albums") && t.albumKey().equals(filter)
                    || mode.equals("Artists") && t.artist.equals(filter)
                    || mode.equals("Folders") && t.folder.equals(filter)
                    || mode.equals("Playlists") && playlistTracks.contains(t.id))) continue;
            selected.add(t);
          }
          if (hasSearch) {
            selected.sort(
                Comparator.comparingInt((Track t) -> matchScore(t, search))
                    .reversed()
                    .thenComparing(t -> t.title, String.CASE_INSENSITIVE_ORDER));
          } else {
            Comparator<Track> comparator =
                switch (ordering) {
                  case "Artist" ->
                      Comparator.comparing((Track t) -> t.artist, String.CASE_INSENSITIVE_ORDER)
                          .thenComparing(t -> t.album)
                          .thenComparingInt(t -> t.number);
                  case "Recently added" -> Comparator.comparingLong((Track t) -> t.added).reversed();
                  case "Most played" ->
                      Comparator.comparingLong((Track t) -> app.stats.counts.getOrDefault(t.id, 0L))
                          .reversed();
                  case "Least played" ->
                      Comparator.comparingLong(t -> app.stats.counts.getOrDefault(t.id, 0L));
                  case "Duration" -> Comparator.comparingLong((Track t) -> t.duration).reversed();
                  default -> Comparator.comparing(t -> t.title, String.CASE_INSENSITIVE_ORDER);
                };
            selected.sort(comparator.thenComparing(t -> t.id));
            if (!filter.isEmpty() && mode.equals("Albums") && ordering.equals("Title"))
              selected.sort(Comparator.comparingInt(t -> t.number));
          }
          List<Entry> result = new ArrayList<>();
          boolean leaf = !filter.isEmpty() || mode.equals("Tracks") || mode.equals("Favorites") || hasSearch;
          if (leaf)
            for (Track t : selected)
              result.add(
                  new Entry(
                      t.title,
                      t.artist,
                      time(t.duration) + " · " + format(t) + (t.favorite ? " · ♥" : ""),
                      t.id,
                      List.of(t),
                      true));
          else if (mode.equals("Playlists")) {
            for (var e : playlists.entrySet()) {
              Set<String> ids = new HashSet<>(app.repo.playlist(e.getKey()));
              List<Track> ts = new ArrayList<>();
              for (Track t : all) if (ids.contains(t.id)) ts.add(t);
              Entry entry =
                  new Entry(
                      e.getValue(),
                      "Плейлист",
                      ts.size() + " треков",
                      "" + e.getKey(),
                      ts,
                      false);
              entry.playlist = e.getKey();
              result.add(entry);
            }
          } else {
            Map<String, List<Track>> groups = new LinkedHashMap<>();
            for (Track t : selected) {
              String k =
                  mode.equals("Albums")
                      ? t.albumKey()
                      : mode.equals("Artists") ? t.artist : t.folder;
              groups.computeIfAbsent(k, key -> new ArrayList<>()).add(t);
            }
            for (var e : groups.entrySet()) {
              List<Track> ts = e.getValue();
              Track t = ts.get(0);
              long duration = 0;
              for (Track tr : ts) duration += tr.duration;
              String name = mode.equals("Albums") ? t.album : e.getKey();
              result.add(
                  new Entry(
                      name,
                      mode.equals("Albums") ? t.artist : "Коллекция",
                      ts.size() + " треков, " + duration / 60000 + " мин",
                      e.getKey(),
                      ts,
                      false));
            }
          }
          app.main.post(
              () -> {
                if (generation != libraryGeneration || page != 2 || libraryList == null) return;
                entries = result;
                visibleTracks = selected;
                adapter.notifyDataSetChanged();
                if (pendingLibraryPosition != null) {
                  libraryList.onRestoreInstanceState(pendingLibraryPosition);
                  pendingLibraryPosition = null;
                }
                libraryStatus.setText(
                    app.scanning
                        ? (isRu() ? "Сканирование…" : "Сканирование…")
                        : !search.isEmpty()
                            ? (isRu() ? "Ничего не найдено\nИзмените запрос поиска" : "No results\nChange search query")
                            : mode.equals("Playlists")
                                ? (isRu() ? "Плейлистов пока нет. Создайте их в разделах библиотеки." : "No playlists yet\nTap section title → New playlist")
                                : (isRu()
                                    ? "В библиотеке пока нет музыки"
                                    : "Your library is empty"));
                if (!group.isEmpty()) {
                  String name =
                      mode.equals("Albums") && selected.size() > 0
                          ? selected.get(0).album
                          : mode.equals("Playlists")
                              ? playlists.getOrDefault(Long.parseLong(group), "Playlist")
                              : group;
                  scene.text("3:88", name);
                  scene.size("3:88", name.length() > 15 ? 24 : 34);
                } else scene.text("3:88", localizedLibraryMode());
              });
        });
  }

  private final class LibraryAdapter extends BaseAdapter {
    public int getCount() {
      return entries.size();
    }

    public Object getItem(int p) {
      return entries.get(p);
    }

    public long getItemId(int p) {
      return entries.get(p).key.hashCode();
    }

    public View getView(int pos, View recycled, android.view.ViewGroup parent) {
      LinearLayout row;
      if (recycled instanceof LinearLayout) row = (LinearLayout) recycled;
      else {
        row = new LinearLayout(MainActivity.this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setDescendantFocusability(android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        row.setPadding(0, 0, 0, sx(20));
        row.setLayoutParams(new AbsListView.LayoutParams(-1, -2));
        row.setMinimumHeight(sx(96));
        ImageView cover = new ImageView(MainActivity.this);
        cover.setId(R.id.track_cover);
        cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        cover.setClipToOutline(true);
        row.addView(cover, new LinearLayout.LayoutParams(sx(84), sx(84)));
        LinearLayout text = new LinearLayout(MainActivity.this);
        text.setOrientation(LinearLayout.VERTICAL);
        text.setPadding(sx(18), 0, 0, 0);
        row.addView(text, new LinearLayout.LayoutParams(0, -2, 1));
        TextView title = label("", 17);
        title.setId(R.id.track_title);
        title.setMaxLines(3);
        title.setEllipsize(TextUtils.TruncateAt.END);
        text.addView(title);
        TextView artist = label("", 12);
        artist.setId(R.id.track_artist);
        artist.setMaxLines(2);
        artist.setEllipsize(TextUtils.TruncateAt.END);
        artist.setPadding(0, sx(6), 0, 0);
        text.addView(artist);
        TextView meta = label("", 11);
        meta.setId(R.id.track_meta);
        meta.setAlpha(.6f);
        meta.setPadding(0, sx(7), 0, 0);
        text.addView(meta);
        TextView more = label("⋯", 23);
        more.setId(R.id.track_more);
        more.setGravity(Gravity.CENTER);
        more.setContentDescription("Действия");
        row.addView(more, new LinearLayout.LayoutParams(Math.max(dp(48),sx(40)), sx(60)));
        MicroMotion.press(row,row,.992f);
        MicroMotion.press(more,more,.96f);
      }
      MicroMotion.reset(row);
      MicroMotion.reset(row.findViewById(R.id.track_more));
      Entry e = entries.get(pos);
      row.setOnClickListener(
          v -> {
            if (e.leaf) play(visibleTracks, visibleTracks.indexOf(e.tracks.get(0)));
            else {
              group = e.key;
              libraryTitle = e.title;
              rebuildLibrary();
              bind();
            }
          });
      row.setOnLongClickListener(
          v -> {
            entryMenu(e);
            return true;
          });
      row.setContentDescription(e.title + ", " + e.subtitle + ", " + e.meta);
      ((TextView) row.findViewById(R.id.track_title)).setText(e.title);
      ((TextView) row.findViewById(R.id.track_artist)).setText(e.subtitle);
      ((TextView) row.findViewById(R.id.track_meta)).setText(e.meta);
      row.findViewById(R.id.track_more).setOnClickListener(v -> entryMenu(e));
      ImageView image = row.findViewById(R.id.track_cover);
      
      image.setBackground(rounded(paper(), 12));
      Art.load(MainActivity.this, image, e.tracks.isEmpty()?null:e.tracks.get(0));
      return row;
    }
  }

  private android.graphics.drawable.Drawable rounded(int color, int radius) {
    if (CarbonSurface.enabled(this)) return new CarbonSurface(this, radius, false);
    GradientDrawable g = new GradientDrawable();
    g.setColor(color);
    g.setCornerRadius(sx(radius));
    g.setStroke(
        Math.max(1, sx(.5f)),
        isDarkTheme() ? 0xff484842 : 0xfffaf9f6);
    return g;
  }

  private void modeDialog() {
    String[] modes = {
      "Albums", "Tracks", "Artists", "Folders", "Favorites", "Playlists", "＋ New playlist"
    };
    String[] titles =
        isRu()
            ? new String[] {
              "Альбомы", "Треки", "Исполнители", "Папки", "Избранное", "Плейлисты", "＋ Новый плейлист"
            }
            : modes;
    new PainMenu(this)
        .setTitle(isRu() ? "Раздел библиотеки" : "Library")
        .setItems(
            titles,
            (d, i) -> {
              if (i == 6) {
                createPlaylist(null);
                return;
              }
              libraryMode = modes[i];
              group = "";
              show(2, true);
            })
        .show();
  }

  private void sortDialog() {
    String[] options = {
      "Title", "Artist", "Recently added", "Most played", "Least played", "Duration"
    };
    String[] titles =
        isRu()
            ? new String[] {
              "Название",
              "Исполнитель",
              "Недавно добавленные",
              "Часто воспроизводимые",
              "Редко воспроизводимые",
              "Длительность"
            }
            : options;
    new PainMenu(this)
        .setTitle(isRu() ? "Сортировка" : "Sort library")
        .setSingleChoiceItems(
            titles,
            Arrays.asList(options).indexOf(sort),
            (d, i) -> {
              sort = options[i];
              rebuildLibrary();
              d.dismiss();
            })
        .show();
  }

  private void searchDialog() {
    EditText input =
        input(
            isRu() ? "Песня, исполнитель, альбом, папка" : "Song, artist, album, folder",
            search);
    new AlertDialog.Builder(this)
        .setTitle(isRu() ? "Поиск по библиотеке" : "Search library")
        .setView(input)
        .setPositiveButton(
            isRu() ? "Найти" : "Search",
            (d, w) -> {
              search = input.getText().toString().trim();
              rebuildLibrary();
            })
        .setNeutralButton(
            isRu() ? "Сбросить" : "Reset",
            (d, w) -> {
              search = "";
              rebuildLibrary();
            })
        .setNegativeButton(isRu() ? "Отмена" : "Cancel", null)
        .show();
  }

  private void entryMenu(Entry e) {
    List<String> options =
        new ArrayList<>(List.of("Воспроизвести", "Воспроизвести следующим", "Добавить в очередь", "Smart DJ"));
    if (e.leaf) options.add(e.tracks.get(0).favorite ? "Убрать из избранного" : "В избранное");
    options.add("Добавить в плейлист");
    if (e.leaf) {
      options.add("Текст и караоке");
      options.add("File details");
      if (libraryMode.equals("Playlists") && !group.isEmpty()) options.add("Убрать из плейлиста");
    }
    if (e.playlist >= 0) options.add("Удалить плейлист");
    new PainMenu(this)
        .setTitle(e.title)
        .setItems(
            options.toArray(new String[0]),
            (d, i) -> {
              String action = options.get(i);
              switch (action) {
                case "Воспроизвести":
                  play(e.tracks, 0);
                  break;
                case "Воспроизвести следующим":
                  enqueue(e.tracks, true);
                  break;
                case "Добавить в очередь":
                  enqueue(e.tracks, false);
                  break;
                case "Smart DJ":
                  if(app.service!=null)app.service.setSmart(true);
                  play(e.tracks, 0);
                  break;
                case "В избранное":
                case "Убрать из избранного":
                  favorite(e.tracks.get(0));
                  break;
                case "Добавить в плейлист":
                  choosePlaylist(e.tracks);
                  break;
                case "Текст и караоке":
                  play(e.tracks, 0);
                  show(7, true);
                  break;
                case "File details":
                  Track t = e.tracks.get(0);
                  info(
                      t.title,
                      t.artist
                          + "\n"
                          + t.album
                          + "\n"
                          + format(t)
                          + " · "
                          + time(t.duration)
                          + "\n"
                          + String.format(Locale.ROOT, "%.2f MB", t.bytes / 1e6)
                          + "\n"
                          + t.folder
                          + "\n\n"
                          + t.uri);
                  break;
                case "Убрать из плейлиста":
                  long list = Long.parseLong(group);
                  app.io.execute(
                      () -> {
                        app.repo.removeFromPlaylist(list, e.tracks.get(0).id);
                        app.main.post(this::rebuildLibrary);
                      });
                  break;
                case "Удалить плейлист":
                  new AlertDialog.Builder(this)
                      .setTitle("Удалить плейлист?")
                      .setMessage("Аудиофайлы останутся на устройстве.")
                      .setPositiveButton(
                          "Удалить",
                          (dd, w) ->
                              app.io.execute(
                                  () -> {
                                    app.repo.deletePlaylist(e.playlist);
                                    app.main.post(this::rebuildLibrary);
                                  }))
                      .setNegativeButton("Отмена", null)
                      .show();
                  break;
              }
            })
        .show();
  }

  private void favorite(Track t) {
    boolean value = !t.favorite;
    t.favorite = value;
    app.io.execute(() -> {app.repo.favorite(t.id, value);app.music.refresh();});
    toast(value ? "В избранном" : "Удалено из избранного");
    if (page == 2) rebuildLibrary();
  }

  private void enqueue(List<Track> tracks, boolean next) {
    if (player == null) return;
    if(app.service!=null)app.service.addScope(tracks,next);
    List<MediaItem> items = new ArrayList<>();
    for (Track t : tracks) items.add(t.mediaItem());
    if (next && player.getMediaItemCount() > 0)
      player.addMediaItems(player.getCurrentMediaItemIndex() + 1, items);
    else player.addMediaItems(items);
    toast("Добавлено в очередь: " + items.size());
  }

  private void createPlaylist(List<Track> add) {
    EditText input = input("Название", "");
    AlertDialog d =
        new AlertDialog.Builder(this)
            .setTitle("Новый плейлист")
            .setView(input)
            .setPositiveButton("Создать", null)
            .setNegativeButton("Отмена", null)
            .create();
    d.setOnShowListener(
        v ->
            d.getButton(-1)
                .setOnClickListener(
                    b -> {
                      String name = input.getText().toString().trim();
                      if (name.isEmpty()) {
                        input.setError("Введите название");
                        return;
                      }
                      app.io.execute(
                          () -> {
                            long id = app.repo.createPlaylist(name);
                            if (add != null) for (Track t : add) app.repo.addToPlaylist(id, t.id);
                            app.main.post(
                                () -> {
                                  toast("Плейлист сохранён");
                                  if (page == 2) rebuildLibrary();
                                });
                          });
                      d.dismiss();
                    }));
    d.show();
  }

  private void choosePlaylist(List<Track> tracks) {
    app.io.execute(
        () -> {
          Map<Long, String> lists = app.repo.playlists();
          app.main.post(
              () -> {
                List<Long> ids = new ArrayList<>(lists.keySet());
                List<String> names = new ArrayList<>(lists.values());
                names.add("＋ New playlist");
                new PainMenu(this)
                    .setTitle("Добавить в плейлист")
                    .setItems(
                        names.toArray(new String[0]),
                        (d, i) -> {
                          if (i == ids.size()) {
                            createPlaylist(tracks);
                            return;
                          }
                          app.io.execute(
                              () -> {
                                for (Track t : tracks) app.repo.addToPlaylist(ids.get(i), t.id);
                                app.main.post(() -> toast("Добавлено в плейлист"));
                              });
                        })
                    .show();
              });
        });
  }

  private EditText input(String hint, String value) {
    EditText e = new EditText(this);
    e.setText(value);
    e.setHint(hint);
    e.setPadding(dp(24), dp(12), dp(24), dp(12));
    e.setTextColor(ink());
    e.setSelectAllOnFocus(true);
    return e;
  }

  private void queue() {
    if (player == null) return;
    List<String> rows = new ArrayList<>();
    for (int i = 0; i < player.getMediaItemCount(); i++) {
      MediaItem item = player.getMediaItemAt(i);
      rows.add(
          (i == player.getCurrentMediaItemIndex() ? "▶  " : "")
              + (i + 1)
              + ". "
              + item.mediaMetadata.title
              + "\n"
              + item.mediaMetadata.artist);
    }
    new PainMenu(this)
        .setTitle("Очередь: " + rows.size())
        .setItems(rows.toArray(new String[0]), (d, index) -> queueItem(index))
        .setPositiveButton("Умная сортировка", (d, w) -> smartSortQueue())
        .setNeutralButton("Порядок", (d, w) -> queueModes())
        .setNegativeButton("Закрыть", null)
        .show();
  }

  private void queueItem(int index) {
    if (player == null || index >= player.getMediaItemCount()) return;
    new PainMenu(this)
        .setTitle("" + player.getMediaItemAt(index).mediaMetadata.title)
        .setItems(
            new String[] {"Воспроизвести", "Поднять", "Опустить", "Убрать"},
            (d, i) -> {
              if (index >= player.getMediaItemCount()) return;
              switch (i) {
                case 0:
                  player.seekTo(index, 0);
                  player.prepare();
                  player.play();
                  break;
                case 1:
                  if (index > 0) player.moveMediaItem(index, index - 1);
                  break;
                case 2:
                  if (index + 1 < player.getMediaItemCount())
                    player.moveMediaItem(index, index + 1);
                  break;
                case 3:
                  if(app.service!=null)app.service.removeScope(player.getMediaItemAt(index).mediaId);
                  player.removeMediaItem(index);
                  break;
              }
              queue();
            })
        .show();
  }

  private void smartSortQueue() {
    if(app.service==null)return;
    app.service.setSmart(true);
    toast(app.music.error.isEmpty()?"Smart DJ: следующий трек по вашему вкусу":app.music.error);
  }

  private void queueModes() {
    if (player == null) return;
    String repeat =
        player.getRepeatMode() == Player.REPEAT_MODE_OFF
            ? "Выключено"
            : player.getRepeatMode() == Player.REPEAT_MODE_ONE ? "Один трек" : "Вся очередь";
    new PainMenu(this)
        .setTitle("Порядок воспроизведения")
        .setItems(
            new String[] {
              "Порядок: " + (app.service!=null&&app.service.smartEnabled()?"Smart DJ":player.getShuffleModeEnabled()?"случайный":"по очереди"),
              "Повтор: " + repeat,
              "Очистить следующие треки"
            },
            (d, i) -> {
              if (i == 0) new PainMenu(this).setTitle("Порядок воспроизведения")
                  .setItems(new String[]{"По очереди","Случайный","Smart DJ"},(dd,mode)->{
                    if(app.service!=null)app.service.setSmart(mode==2);
                    player.setShuffleModeEnabled(mode==1);
                  }).show();
              else if (i == 1) player.setRepeatMode((player.getRepeatMode() + 1) % 3);
              else {
                if(app.service!=null)app.service.clearUpcoming();
                player.removeMediaItems(
                    Math.max(0, player.getCurrentMediaItemIndex() + 1), player.getMediaItemCount());
              }
            })
        .show();
  }

  private void playerMenu() {
    Track t = current();
    String[] names = {
      "Текст и караоке",
      "Очередь",
      t != null && t.favorite ? "Убрать из избранного" : "В избранное",
      "Добавить в плейлист",
      "Таймер сна",
      "Скорость воспроизведения",
      "Эквалайзер",
      "Настройки",
      "Smart DJ и сохранённые вайбы", "О треке", "Любимый момент"
    };
    new PainMenu(this)
        .setTitle(t == null ? "Плеер" : t.title)
        .setItems(
            names,
            (d, i) -> {
              switch (i) {
                case 0:
                  show(7, true);
                  break;
                case 1:
                  queue();
                  break;
                case 2:
                  if (t != null) favorite(t);
                  break;
                case 3:
                  if (t != null) choosePlaylist(List.of(t));
                  break;
                case 4:
                  sleepDialog();
                  break;
                case 5:
                  speedDialog();
                  break;
                case 6:
                  equalizer();
                  break;
                case 7:
                  show(6, true);
                  break;
                case 8:
                  smartDjMenu();
                  break;
                case 9:
                  if(t!=null)trackInfo(t);
                  break;
                case 10:
                  if(t!=null)momentMenu(t);
                  break;
              }
            })
        .show();
  }

  private void sleepDialog() {
    int[] values = {0, 15, 30, 60, 90, -1};
    new PainMenu(this)
        .setTitle(
            "Таймер сна"
                + (app.service != null && app.service.sleepDeadline > 0 ? " включён" : ""))
        .setItems(
            new String[] {"Выключено", "15 мин", "30 мин", "60 мин", "90 мин", "В конце трека"},
            (d, i) -> {
              if (app.service != null) {
                app.service.sleep(values[i]);
                toast(i == 0 ? "Таймер выключен" : "Таймер сна установлен");
              }
            })
        .show();
  }

  private void speedDialog() {
    float[] speeds = {.75f, 1f, 1.25f, 1.5f, 2f};
    new PainMenu(this)
        .setTitle("Скорость воспроизведения")
        .setItems(
            new String[] {"0.75×", "1×", "1.25×", "1.5×", "2×"},
            (d, i) -> {
              app.prefs.edit().putFloat("speed", speeds[i]).apply();
              if (app.service != null) app.service.applyPreferences();
            })
        .show();
  }

  private void equalizer() {
    String[] rows={"Автоэквалайзер: "+state("autoEq",false),"Умная громкость: "+state("smartVolume",false),"Ручной эквалайзер","Выключить эквалайзер","Предел громкости: "+app.prefs.getInt("volumeLimit",100)+"%","Системная панель звука"};
    new PainMenu(this).setTitle("Звук").setItems(rows,(d,i)->{
      if(i==0){flip("autoEq",false);}
      else if(i==1)flip("smartVolume",false);
      else if(i==2){manualEqualizer();return;}
      else if(i==3)app.prefs.edit().putBoolean("autoEq",false).putBoolean("equalizer",false).apply();
      else if(i==4){comfortSettings();return;}
      else {
        if(app.service==null)return;
        Intent intent=new Intent(AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL)
            .putExtra(AudioEffect.EXTRA_AUDIO_SESSION,app.service.player.getAudioSessionId())
            .putExtra(AudioEffect.EXTRA_PACKAGE_NAME,getPackageName());
        try{startActivity(intent);}catch(ActivityNotFoundException e){toast("Системная панель недоступна. Используйте встроенный эквалайзер.");}return;
      }
      if(app.service!=null)app.service.applyPreferences();bind();
    }).setPositiveButton("Как работает",(d,w)->info("Звук","Автоэквалайзер мягко корректирует баланс поверх ручной настройки. Можно поднять бас в ручном эквалайзере и оставить автоматику включённой. Умная громкость измеряет звук после эквалайзера и сглаживает перепады; защита пиков работает совместно.\n\nПри звонке или другом аудио PAIN подчиняется аудиофокусу Android. Обе функции можно отключить.")).setNegativeButton("Закрыть",null).show();
  }

  private void manualEqualizer(){
    LinearLayout box=new LinearLayout(this);box.setOrientation(LinearLayout.VERTICAL);box.setPadding(dp(24),dp(16),dp(24),dp(16));
    ScrollView scroll=new ScrollView(this);scroll.addView(box);
    JSONArray saved;try{saved=new JSONArray(app.prefs.getString("eqBands","[]"));}catch(Exception e){saved=new JSONArray();}
    SeekBar[] sliders=new SeekBar[8];
    for(int i=0;i<8;i++){
      final String frequency=AudioDsp.FREQUENCIES[i]>=1000?String.format(Locale.ROOT,"%.1f кГц",AudioDsp.FREQUENCIES[i]/1000):(int)AudioDsp.FREQUENCIES[i]+" Гц";
      TextView caption=label(frequency,14);box.addView(caption);
      SeekBar slider=new SeekBar(this);if(CarbonSurface.enabled(this))CarbonSurface.style(slider);slider.setMax(24);slider.setProgress(Math.max(0,Math.min(24,12+saved.optInt(i,0))));sliders[i]=slider;box.addView(slider);
      caption.setText(frequency+"   "+(slider.getProgress()-12)+" дБ");
      slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
        public void onProgressChanged(SeekBar s,int p,boolean u){caption.setText(frequency+"   "+(p-12)+" дБ");}
        public void onStartTrackingTouch(SeekBar s){}public void onStopTrackingTouch(SeekBar s){}
      });
    }
    TextView reductionTitle=label(isRu()?"Приглушение":"Reduction",17);reductionTitle.setPadding(0,dp(20),0,dp(8));box.addView(reductionTitle);
    box.addView(label(isRu()?"Это частотная коррекция, а не разделение дорожек. Вместе с вокалом и гитарой может ослабнуть другая музыка; в моно меняется вся середина.":"These controls affect frequency ranges, not separate tracks. Other instruments may also become quieter; mono recordings lose midrange too.",12));
    JSONArray reduction;try{reduction=new JSONArray(app.prefs.getString("mixReduction","[]"));}catch(Exception e){reduction=new JSONArray();}
    SeekBar[] reductionSliders=new SeekBar[4];
    String[] reductionNames=isRu()?new String[]{"Вокал / центр","Бас","Гитары / середина","Тарелки / высокие"}:new String[]{"Vocals / centre","Bass","Guitars / midrange","Cymbals / treble"};
    for(int i=0;i<4;i++){
      final String name=reductionNames[i];TextView caption=label(name,14);box.addView(caption);
      SeekBar slider=new SeekBar(this);if(CarbonSurface.enabled(this))CarbonSurface.style(slider);slider.setMax(100);slider.setProgress(Math.max(0,Math.min(100,reduction.optInt(i,0))));slider.setContentDescription(name);reductionSliders[i]=slider;box.addView(slider);
      caption.setText(String.format(Locale.getDefault(),"%s   %d%%",name,slider.getProgress()));
      slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){public void onProgressChanged(SeekBar s,int value,boolean user){caption.setText(String.format(Locale.getDefault(),"%s   %d%%",name,value));}public void onStartTrackingTouch(SeekBar s){}public void onStopTrackingTouch(SeekBar s){}});
    }
    new AlertDialog.Builder(this).setTitle("Эквалайзер").setView(scroll).setPositiveButton("Применить",(d,w)->{
      JSONArray values=new JSONArray();for(SeekBar slider:sliders)values.put(slider.getProgress()-12);
      JSONArray mix=new JSONArray();for(SeekBar slider:reductionSliders)mix.put(slider.getProgress());
      app.prefs.edit().putString("eqBands",values.toString()).putString("mixReduction",mix.toString()).putBoolean("equalizer",true).apply();
      if(app.service!=null)app.service.applyPreferences();bind();
    }).setNeutralButton("Сбросить",(d,w)->{app.prefs.edit().putString("eqBands","[]").remove("mixReduction").putBoolean("equalizer",false).putBoolean("autoEq",false).apply();if(app.service!=null)app.service.applyPreferences();bind();}).setNegativeButton("Отмена",null).show();
  }

  private void smartDjMenu(){
    Track t=current();boolean enabled=app.service!=null&&app.service.smartEnabled();
    String reason=app.service==null?"":app.service.smartReason;
    new PainMenu(this).setTitle("Smart DJ").setItems(new String[]{
      isRu()?"Музыка по настроению":"Music by mood", "Подбор: "+(enabled?"включён":"выключен"),"Почему этот трек","Сохранить вайб текущего трека","Сохранённые вайбы","Исключить текущий трек из подбора","Вернуть исключённые треки"},(d,i)->{
      try{
        if(i==0)moodMenu();
        else if(i==1){if(app.service!=null)app.service.setSmart(!enabled);toast(app.music.error.isEmpty()?"Smart DJ: "+state("smartDj",false):app.music.error);}
        else if(i==2)info(t==null?"Smart DJ":t.title,reason.isEmpty()?"Этот трек выбран вручную или запущен из сохранённой очереди.":reason);
        else if(i==3&&t!=null){EditText name=input("Название вайба",t.title);new AlertDialog.Builder(this).setTitle("Сохранить вайб").setView(name).setPositiveButton("Сохранить",(dd,w)->{
          try{changeVibe(new JSONObject().put("action","save").put("track",t.id).put("name",name.getText().toString()));}catch(Exception ignored){}
        }).setNegativeButton("Отмена",null).show();}
        else if(i==4)savedVibes();
        else if(i==5&&t!=null){JSONArray excluded=new JSONArray(app.prefs.getString("djExcluded","[]"));boolean has=false;for(int n=0;n<excluded.length();n++)if(t.id.equals(excluded.optString(n)))has=true;if(!has)excluded.put(t.id);app.prefs.edit().putString("djExcluded",excluded.toString()).apply();app.music.refresh();toast("Трек исключён из Smart DJ. Файл остаётся в библиотеке.");}
        else if(i==6){app.prefs.edit().putString("djExcluded","[]").apply();app.music.refresh();toast("Исключения сброшены");}
      }catch(Exception e){toast("Не удалось сохранить настройку");}
    }).setNegativeButton("Закрыть",null).show();
  }

  private void moodMenu() {
    boolean ru = isRu();
    MobilePalette palette = new MobilePalette(app);
    AppSheet sheet = new AppSheet(this, ru ? "Музыка по настроению" : "Music by mood", palette.paper, palette.ink, palette.dark);
    TextView status = sheet.text(ru ? "Ищем подходящие треки…" : "Finding matching tracks…", 14);
    sheet.show();
    app.music.moods(ru, (result, error) -> {
      if (!sheet.dialog.isShowing() || isFinishing() || isDestroyed()) return;
      if (error != null || result == null) {
        status.setText(ru ? "Не удалось собрать подборку. Попробуйте ещё раз." : "Could not build the mix. Try again.");
        return;
      }
      boolean found = false;
      JSONArray moods = result.optJSONArray("items");
      List<JSONObject> choices = new ArrayList<>();
      if (moods != null) for (int i = 0; i < moods.length(); i++) {
        JSONObject mood = moods.optJSONObject(i);
        if (mood != null && mood.optJSONArray("ids") != null) choices.add(mood);
      }
      choices.sort(Comparator.comparing(mood -> mood.optJSONArray("ids").length() == 0));
      int shown = 0;
      for (JSONObject mood : choices) {
        JSONArray ids = mood.optJSONArray("ids");
        boolean enabled = ids.length() > 0;
        found |= enabled;
        String description = enabled ? mood.optString("description") : ru ? "Нет подходящих треков" : "No matching tracks";
        TextView choice = sheet.button(mood.optString("label"), description, () -> {
          if (player == null) {
            status.setVisibility(View.VISIBLE);
            status.setText(ru ? "Плеер подключается…" : "Connecting to the player…");
            return;
          }
          Set<String> excluded = new HashSet<>();
          try {
            JSONArray currentExcluded = new JSONArray(app.prefs.getString("djExcluded", "[]"));
            for (int j = 0; j < currentExcluded.length(); j++) excluded.add(currentExcluded.optString(j));
          } catch (org.json.JSONException ignored) {}
          List<Track> tracks = new ArrayList<>();
          for (int j = 0; j < ids.length(); j++) {
            Track track = app.track(ids.optString(j));
            if (track != null && !excluded.contains(track.id)) tracks.add(track);
          }
          if (tracks.isEmpty()) {
            status.setVisibility(View.VISIBLE);
            status.setText(ru ? "Подходящие треки больше недоступны." : "The matching tracks are no longer available.");
            return;
          }
          sheet.dialog.dismiss();
          play(tracks, 0);
        }, false, false);
        choice.setEnabled(enabled);
        choice.setFocusable(enabled);
        if (!enabled) choice.setAlpha(.6f);
        if (shown < 5 && MicroMotion.enabled(choice)) {
          float alpha = enabled ? 1f : .6f;
          choice.setAlpha(0f);
          choice.setTranslationY(dp(8));
          choice.animate().alpha(alpha).translationY(0f).setDuration(180)
              .setStartDelay(shown * 24L).setInterpolator(MicroMotion.EASE).start();
        }
        shown++;
      }
      if (found) status.setVisibility(View.GONE);
      else if (app.tracks.isEmpty()) status.setText(ru ? "Добавьте музыку в фонотеку." : "Add music to your library.");
      else status.setText(ru ? "Нужны жанровые теги или данные о звучании. Послушайте ещё несколько треков и попробуйте снова."
          : "Mood mixes need genre tags or audio data. Play a few more tracks and try again.");
    });
  }

  private void changeVibe(JSONObject request){app.music.call("vibe",request,(data,error)->{
    if(error!=null){toast(error);return;}
    app.music.saveVibes(data);
    if(app.service!=null)app.service.refreshSmart(false);toast("Вайб сохранён");
  });}
  private void savedVibes(){
    try{
      JSONObject state=new JSONObject(app.prefs.getString("djVibes","{}"));JSONArray items=state.optJSONArray("items");
      if(items==null||items.length()==0){info("Сохранённые вайбы","Выберите трек, послушайте его и сохраните его звучание через меню Smart DJ.");return;}
      String[] names=new String[items.length()+1];names[0]="Отпустить вайб";
      for(int i=0;i<items.length();i++){JSONObject item=items.getJSONObject(i);names[i+1]=(item.optString("id").equals(state.optString("activeId"))?"✓ ":"")+item.optString("name");}
      new PainMenu(this).setTitle("Сохранённые вайбы").setItems(names,(d,index)->{
        try{if(index==0){changeVibe(new JSONObject().put("action","activate"));return;}
          String id=items.getJSONObject(index-1).getString("id");new PainMenu(this).setTitle(names[index]).setItems(new String[]{"Включить","Удалить"},(dd,i)->{
            try{changeVibe(new JSONObject().put("action",i==0?"activate":"delete").put("id",id));}catch(Exception ignored){}
          }).show();
        }catch(Exception ignored){}
      }).setNegativeButton("Закрыть",null).show();
    }catch(Exception e){toast("Не удалось прочитать вайбы");}
  }

  private AppSheet panel(String title){return new AppSheet(this,title,paper(),ink(),isDarkTheme());}
  private void quickTools(){
    AppSheet sheet=panel(isRu()?"Всё под рукой":"Your music tools");
    if(app.prefs.contains("playbackHandoff"))sheet.button(isRu()?"Продолжить с компьютера":"Continue from computer",null,this::resumeFromPC);
    sheet.button(isRu()?"Отчёт за неделю":"Weekly report",isRu()?"Время, график и любимая музыка":"Listening time, chart and favorites",this::weeklyReport);
    sheet.button("Smart DJ",isRu()?"Рекомендации и сохранённые вайбы":"Recommendations and saved vibes",this::smartDjMenu);
    sheet.button(isRu()?"20 графиков как на ПК":"20 desktop listening charts",null,()->ChartGallery.open(this,app));
    sheet.button(isRu()?"Звук и эквалайзер":"Sound & equalizer",null,this::equalizer);
    sheet.button(isRu()?"Текст и караоке":"Lyrics & karaoke",null,()->{if(current()!=null)show(7,true);else toast(isRu()?"Сначала выберите трек":"Choose a track first");});
    sheet.button(isRu()?"Исключённые треки":"Excluded tracks",isRu()?"Вернуть в рекомендации или удалить навсегда":"Restore recommendations or remove from library",this::excludedTracks);
    sheet.button(isRu()?"Библиотека и файлы":"Library & files",null,this::scanOptions);
    sheet.button(isRu()?"Устройства и синхронизация":"Devices & sync",null,this::syncOptions);
    sheet.button(isRu()?"Внешний вид":"Appearance",null,this::appearance);
    sheet.button(isRu()?"Очередь воспроизведения":"Playback queue",null,this::queue);
    sheet.button(isRu()?"Избранное":"Favorites",null,()->{libraryMode="Favorites";group="";show(2,true);});
    sheet.button(isRu()?"Плейлисты":"Playlists",null,()->{libraryMode="Playlists";group="";show(2,true);});
    sheet.button(isRu()?"Таймер сна":"Sleep timer",null,this::sleepDialog);
    sheet.button(isRu()?"Скорость воспроизведения":"Playback speed",null,this::speedDialog);
    sheet.button(isRu()?"Любимый момент трека":"Favorite track moment",null,()->{if(current()!=null)momentMenu(current());else toast(isRu()?"Выберите трек":"Choose a track");});
    sheet.button(isRu()?"Комфорт и история":"Comfort & history",null,this::comfortSettings);
    sheet.button(isRu()?"Все настройки":"All settings",null,()->show(6,true));sheet.show();
  }
  private void excludedTracks(){
    AppSheet sheet=panel(isRu()?"Исключённые треки":"Excluded tracks");
    sheet.text(isRu()?"Исключение отключает рекомендации. Удаление очищает библиотеку и передаётся на ПК при синхронизации.":"Exclusion stops recommendations. Removal cleans the library and reaches your PC at the next sync.",14);
    try{
      JSONArray ids=new JSONArray(app.prefs.getString("djExcluded","[]"));int count=0;
      for(int i=0;i<ids.length();i++){String id=ids.getString(i);Track track=app.track(id);if(track==null)continue;count++;
        sheet.button(track.title+" · "+track.artist,null,()->{
          AppSheet actions=panel(track.title);
          actions.button(isRu()?"Вернуть в рекомендации":"Restore recommendations",null,()->{try{JSONArray old=new JSONArray(app.prefs.getString("djExcluded","[]")),next=new JSONArray();for(int j=0;j<old.length();j++)if(!old.getString(j).equals(id))next.put(old.getString(j));app.prefs.edit().putString("djExcluded",next.toString()).apply();app.music.refresh();excludedTracks();}catch(Exception error){toast(error.getMessage());}});
          actions.button(isRu()?"Удалить из библиотеки на всех устройствах":"Remove from library on all devices",isRu()?"Также очистит плейлисты и историю этого трека":"Also clears playlists and this track’s history",()->{
            AppSheet confirm=panel(isRu()?"Удалить этот трек?":"Remove this track?");
            confirm.text(isRu()?"Исходный файл вне PAIN останется, но больше не появится после сканирования. Офлайн-ПК очистится при следующей синхронизации.":"Original files outside PAIN are kept and hidden from future scans. An offline PC is cleaned at the next sync.",15);
            confirm.button(isRu()?"Удалить навсегда":"Remove permanently",null,()->app.io.execute(()->{try{app.repo.removals.remove(track);app.companion.generation++;app.refresh();app.main.post(()->toast(isRu()?"Удалено. Ожидает синхронизации с ПК.":"Removed. Waiting for PC sync."));}catch(Exception error){app.main.post(()->toast(error.getMessage()));}}),true,true);confirm.show();
          },true,true);actions.show();
        });
      }
      if(count==0)sheet.text(isRu()?"Исключённых треков нет":"No excluded tracks",16);
    }catch(Exception error){sheet.text(error.getMessage(),14);}sheet.show();
  }
  private void resumeFromPC(){
    if(player==null){toast(isRu()?"Плеер подключается. Повторите через секунду.":"Player is connecting. Try again in a moment.");return;}
    String raw=app.prefs.getString("playbackHandoff",null);if(raw==null)return;
    app.io.execute(()->{try{JSONObject saved=new JSONObject(raw);Track track=PlaybackHandoff.resolve(app,saved.getJSONObject("track"));
      if(track==null)throw new IllegalStateException(isRu()?"Трек недоступен. Повторите синхронизацию.":"Track unavailable. Sync again.");
      long position=saved.getLong("positionMs");app.main.post(()->{if(player==null||isFinishing())return;player.setMediaItem(track.mediaItem(),Math.min(position,Math.max(0,track.duration-1)));player.prepare();player.play();if(raw.equals(app.prefs.getString("playbackHandoff",null)))app.prefs.edit().remove("playbackHandoff").apply();show(1,true);});
    }catch(Exception error){app.main.post(()->toast(error.getMessage()));}});
  }

  private void weeklyReport(){
    app.io.execute(()->{LocalDate end=LocalDate.now().plusDays(1),start=end.minusDays(7);Repository.Stats report=app.repo.stats(start.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli());
      app.main.post(()->{if(isFinishing()||isDestroyed())return;AppSheet sheet=panel(isRu()?"Ваша неделя в музыке":"Your week in music");
        sheet.text(start+" — "+end.minusDays(1),14);sheet.text(Repository.formatTime(report.heard),32);
        sheet.text(isRu()?report.unique+" треков · "+report.artists.size()+" исполнителей":report.unique+" songs · "+report.artists.size()+" artists",16);
        sheet.content.addView(new WeekChart(this,report.days,start,ink(),CarbonSurface.enabled(this)?ink():isDarkTheme()?0xffd5b5f3:0xff76539a),new LinearLayout.LayoutParams(-1,dp(190)));
        sheet.text(isRu()?"Любимая музыка":"Most played",20);
        report.trackMs.entrySet().stream().filter(e->app.track(e.getKey())!=null).sorted(Map.Entry.<String,Long>comparingByValue().reversed()).limit(5).forEach(e->{Track track=app.track(e.getKey());sheet.button(track.title,track.artist+" · "+Repository.formatTime(e.getValue()),()->play(List.of(track),0));});
        if(report.heard==0)sheet.text(isRu()?"Послушайте музыку — здесь появится ваш отчёт.":"Listen to music to build your report.",15);
        sheet.button(isRu()?"Вся статистика":"All listening stats",null,()->show(5,true));
        sheet.button((isRu()?"Уведомление раз в неделю: ":"Weekly notification: ")+state("weeklyReport",false),null,()->{flip("weeklyReport",false);WeeklyReportJob.schedule(app);if(Build.VERSION.SDK_INT>=33&&app.prefs.getBoolean("weeklyReport",false)&&checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED)requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},102);weeklyReport();});sheet.show();
      });
    });
  }

  private void scanOptions() {
    String[] options = {
      app.scanning ? "Сканирование…" : "Сканировать устройство",
      "Выбрать аудиофайлы",
      "Минимальная длительность: " + app.prefs.getInt("minimumSeconds", 10) + " сек",
      "Исключённые папки",
      "Только музыка: " + state("musicOnly", true),
      "Автосканирование: " + state("autoScan", true),
      "Playlists",
      "Исключённые треки · удалить из библиотеки"
    };
    new PainMenu(this)
        .setTitle("Музыка на устройстве")
        .setMessage(null)
        .setItems(
            options,
            (d, i) -> {
              switch (i) {
                case 0:
                  requestScan();
                  break;
                case 1:
                  Intent pick =
                      new Intent(Intent.ACTION_OPEN_DOCUMENT)
                          .setType("audio/*")
                          .addCategory(Intent.CATEGORY_OPENABLE)
                          .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                  startActivityForResult(pick, AUDIO_FILES);
                  break;
                case 2:
                  int[] seconds = {0, 5, 10, 30, 60};
                  new PainMenu(this)
                      .setTitle("Минимальная длительность")
                      .setItems(
                          new String[] {
                            "Все файлы", "5 секунд", "10 секунд", "30 секунд", "60 секунд"
                          },
                          (dd, n) -> {
                            app.prefs.edit().putInt("minimumSeconds", seconds[n]).apply();
                            app.scan();
                          })
                      .show();
                  break;
                case 3:
                  EditText e =
                      input(
                          "Одна папка / часть пути на строку",
                          app.prefs.getString("excludedFolders", ""));
                  e.setMinLines(4);
                  new AlertDialog.Builder(this)
                      .setTitle("Исключённые папки")
                      .setMessage("Например: Ringtones или Recordings. Файлы не удаляются.")
                      .setView(e)
                      .setPositiveButton(
                          "Сохранить",
                          (dd, w) -> {
                            app.prefs
                                .edit()
                                .putString("excludedFolders", e.getText().toString())
                                .apply();
                            app.scan();
                          })
                      .setNegativeButton("Отмена", null)
                      .show();
                  break;
                case 4:
                  flip("musicOnly", true);
                  app.scan();
                  break;
                case 5:
                  flip("autoScan", true);
                  break;
                case 7:
                  excludedTracks();
                  break;
                case 6:
                  libraryMode = "Playlists";
                  group = "";
                  show(2, true);
                  break;
              }
            })
        .setNegativeButton("Закрыть", null)
        .show();
  }

  private void requestScan() {
    if (app.hasPermission()) {
      app.scan();
      return;
    }
    requestPermissions(
        new String[] {
          Build.VERSION.SDK_INT >= 33
              ? Manifest.permission.READ_MEDIA_AUDIO
              : Manifest.permission.READ_EXTERNAL_STORAGE
        },
        100);
  }

  @Override
  public void onRequestPermissionsResult(int code, String[] permissions, int[] grants) {
    super.onRequestPermissionsResult(code, permissions, grants);
    if (code == 100) {
      if (grants.length > 0 && grants[0] == android.content.pm.PackageManager.PERMISSION_GRANTED) {
        app.scan();
        if (Build.VERSION.SDK_INT >= 33
            && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != android.content.pm.PackageManager.PERMISSION_GRANTED)
          requestPermissions(new String[] {Manifest.permission.POST_NOTIFICATIONS}, 101);
      } else
        info(
            "Доступ к музыке",
            "Без разрешения нажмите «Добавить музыку» и выберите аудиофайлы вручную."
                + " Разрешение также доступно в системных настройках приложения.");
    }
  }

  private void flip(String key, boolean defaultValue) {
    app.prefs.edit().putBoolean(key, !app.prefs.getBoolean(key, defaultValue)).apply();
  }

  private void wallpaperOptions(){
    AppSheet sheet=panel(isRu()?"Фон главной":"Home wallpaper");
    sheet.button((isRu()?"Показывать изображение: ":"Show wallpaper: ")+state("homeWallpaperEnabled",true),null,()->{flip("homeWallpaperEnabled",true);show(page,false);});
    sheet.button(isRu()?"Выбрать своё изображение":"Choose your image",isRu()?"До 5 МБ. Сохраняется только на телефоне.":"Up to 5 MB. Stored only on your phone.",()->startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE),WALLPAPER));
    sheet.button(isRu()?"Вернуть сакуру":"Restore sakura",null,()->{new java.io.File(getFilesDir(),"home-wallpaper.bin").delete();SakuraArt.custom(null);app.prefs.edit().putBoolean("homeWallpaperEnabled",true).apply();show(page,false);});sheet.show();
  }
  private void saveWallpaper(Uri uri){
    app.io.execute(()->{java.io.File temp=new java.io.File(getFilesDir(),"home-wallpaper.tmp");try{
      try(java.io.InputStream in=getContentResolver().openInputStream(uri);java.io.OutputStream out=new java.io.FileOutputStream(temp)){if(in==null)throw new java.io.IOException("Изображение недоступно");byte[] buffer=new byte[32768];int size=0;for(int n;(n=in.read(buffer))!=-1;){size+=n;if(size>5*1024*1024)throw new java.io.IOException("Изображение должно быть не больше 5 МБ");out.write(buffer,0,n);}}
      Bitmap decoded=SakuraArt.decode(temp);java.nio.file.Files.move(temp.toPath(),new java.io.File(getFilesDir(),"home-wallpaper.bin").toPath(),java.nio.file.StandardCopyOption.REPLACE_EXISTING);
      app.prefs.edit().putBoolean("homeWallpaperEnabled",true).commit();SakuraArt.custom(decoded);app.main.post(()->{if(!isFinishing())show(page,false);});
    }catch(Exception error){app.main.post(()->toast(error.getMessage()));}finally{temp.delete();}});
  }

  private void appearance() {
    String[] options = {
      (isRu() ? "Язык интерфейса: " : "Language: ") + (isRu() ? "Русский" : "English"),
      (isRu() ? "Тема: " : "Theme: ") + (isRu()?themeName():app.prefs.getString("theme", "sakura")),
      (isRu() ? "Глубина рельефа: " : "Relief depth: ") + app.prefs.getInt("depth", 72) + "%",
      (isRu() ? "Анимации: " : "Motion: ") + state("motion", true),
      (isRu() ? "Вращение диска: " : "Disc motion: ") + state("discMotion", true),
      (isRu() ? "Высокая частота кадров: " : "High refresh rate: ") + state("highRefresh", true),
      (isRu() ? "Тактильный отклик: " : "Haptics: ") + state("haptic", true),
      isRu() ? "Масштаб текста" : "Размер текста",
      isRu() ? "Ваше имя" : "Your name",
      isRu() ? "Фон главной" : "Home wallpaper"
    };
    new PainMenu(this)
        .setTitle(isRu() ? "Внешний вид и язык" : "Appearance & Language")
        .setItems(
            options,
            (d, i) -> {
              switch (i) {
                case 0:
                  new PainMenu(this)
                      .setTitle(isRu() ? "Язык интерфейса" : "Language")
                      .setItems(
                          new String[] {"English (Default)", "Русский"},
                          (dd, n) -> {
                            app.prefs.edit().putString("lang", n == 1 ? "ru" : "en").apply();
                            show(page, false);
                          })
                      .show();
                  break;
                case 1:
                  new PainMenu(this)
                      .setTitle("Тема")
                      .setItems(
                          isRu() ? new String[] {"Сакура · Ночь", "Тёплая бумага", "Туман", "Графит", "Ночь", "Карбон"} : new String[] {"Sakura · Night", "Warm paper", "Mist", "Graphite", "Night", "Carbon"},
                          (dd, n) -> {
                            app.prefs
                                .edit()
                                .putString("theme", new String[] {"sakura", "paper", "mist", "dark", "night", "carbon"}[n])
                                .apply();
                            setTheme(CarbonSurface.enabled(this)?R.style.CarbonAppTheme:isDarkTheme()?R.style.DarkAppTheme:R.style.AppTheme);
                            show(page, false);
                          })
                      .show();
                  break;
                case 2:
                  slider(
                      "Глубина рельефа",
                      0,
                      100,
                      app.prefs.getInt("depth", 72),
                      n -> {
                        app.prefs.edit().putInt("depth", n).apply();
                        show(page, false);
                      });
                  break;
                case 3:
                  flip("motion", true);
                  break;
                case 4:
                  flip("discMotion", true);
                  break;
                case 5:
                  flip("highRefresh", true);
                  WindowManager.LayoutParams p = getWindow().getAttributes();
                  p.preferredDisplayModeId = 0;
                  getWindow().setAttributes(p);
                  requestRefreshRate();
                  break;
                case 6:
                  flip("haptic", true);
                  break;
                case 7:
                  new PainMenu(this)
                      .setTitle("Размер текста")
                      .setItems(
                          new String[] {"100%", "110%", "120%"},
                          (dd, n) -> {
                            app.prefs.edit().putFloat("textScale", 1 + n * .1f).apply();
                            show(page, false);
                          })
                      .show();
                  break;
                case 9:
                  wallpaperOptions();
                  break;
                case 8:
                  EditText input = input("Имя", app.prefs.getString("name", ""));
                  input.setFilters(new InputFilter[] {new InputFilter.LengthFilter(20)});
                  new AlertDialog.Builder(this)
                      .setTitle(isRu() ? "Ваше имя" : "Your name")
                      .setView(input)
                      .setPositiveButton(
                          "Сохранить",
                          (dd, n) -> {
                            String name = input.getText().toString().trim();
                            app.prefs
                                .edit()
                                .putString("name", name.isEmpty() ? "друг" : name)
                                .apply();
                            bind();
                          })
                      .setNegativeButton("Отмена", null)
                      .show();
                  break;
              }
            })
        .show();
  }

  private void syncOptions() {
    String ip = app.syncServer != null ? app.syncServer.getLocalIp() : "127.0.0.1";
    String[] items = {
      (isRu() ? "Адрес сервера: http://" : "Server URL: http://") + ip + ":8865",
      isRu() ? "Отправить сигнал поиска в сеть (UDP)" : "Broadcast network discovery (UDP)",
      isRu() ? "Экспорт библиотеки в файл" : "Export library to JSON file",
      isRu() ? "Перезапустить сервер синхронизации" : "Restart sync server"
    };
    new PainMenu(this)
        .setTitle(isRu() ? "Синхронизация с Windows" : "Windows & Desktop Sync")
        .setItems(
            items,
            (d, i) -> {
              switch (i) {
                case 0:
                  android.content.ClipboardManager cm =
                      (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                  if (cm != null) {
                    cm.setPrimaryClip(
                        android.content.ClipData.newPlainText(
                            "Pain Sync IP", "http://" + ip + ":8865"));
                    toast(isRu() ? "Адрес скопирован в буфер" : "URL copied to clipboard");
                  }
                  break;
                case 1:
                  if (app.syncServer != null) {
                    app.syncServer.broadcastDiscovery();
                    toast(isRu() ? "Сигнал отправлен в сеть" : "Discovery broadcast sent");
                  }
                  break;
                case 2:
                  try {
                    String json = app.repo.exportJson();
                    java.io.File exportFile = new java.io.File(getExternalFilesDir(null), "pain_library_export.json");
                    try (java.io.FileWriter fw = new java.io.FileWriter(exportFile)) {
                      fw.write(json);
                    }
                    toast(isRu() ? ("Экспортировано: " + exportFile.getName()) : ("Exported to " + exportFile.getName()));
                  } catch (Exception e) {
                    toast("Ошибка экспорта: " + e.getMessage());
                  }
                  break;
                case 3:
                  if (app.syncServer != null) {
                    app.syncServer.stop();
                    app.syncServer.start();
                    toast(isRu() ? "Сервер перезапущен" : "Sync server restarted");
                    bind();
                  }
                  break;
              }
            })
        .show();
  }

  private void slider(
      String title, int min, int max, int current, java.util.function.IntConsumer save) {
    LinearLayout box = new LinearLayout(this);
    box.setOrientation(LinearLayout.VERTICAL);
    box.setPadding(dp(24), dp(18), dp(24), dp(10));
    TextView value = label("" + current, 18);
    box.addView(value);
    SeekBar seek = new SeekBar(this);
    if (CarbonSurface.enabled(this)) CarbonSurface.style(seek);
    seek.setMax(max - min);
    seek.setProgress(current - min);
    box.addView(seek);
    seek.setOnSeekBarChangeListener(
        new SeekBar.OnSeekBarChangeListener() {
          public void onProgressChanged(SeekBar s, int p, boolean u) {
            value.setText("" + (p + min));
          }

          public void onStartTrackingTouch(SeekBar s) {}

          public void onStopTrackingTouch(SeekBar s) {}
        });
    new AlertDialog.Builder(this)
        .setTitle(title)
        .setView(box)
        .setPositiveButton("Сохранить", (d, w) -> save.accept(seek.getProgress() + min))
        .setNegativeButton("Отмена", null)
        .show();
  }

  private void addRecapEntry() {
    MobilePalette palette = new MobilePalette(app);
    Button button = new Button(this);
    button.setAllCaps(false);
    button.setText(isRu() ? "◉    Итоги года" : "◉    Year in music");
    button.setContentDescription(isRu() ? "Итоги года" : "Year in music");
    button.setTextColor(palette.ink);
    GradientDrawable background = new GradientDrawable();
    background.setColor(palette.surface);
    background.setStroke(dp(1), palette.accent);
    background.setCornerRadius(dp(palette.carbon ? 6 : 22));
    button.setBackground(background);
    button.setMinHeight(dp(48));
    LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, -2);
    params.setMargins(dp(18), dp(4), dp(18), dp(4));
    params.gravity = Gravity.END;
    body.addView(button, params);
    recapEntry = button;
    button.setOnClickListener(v -> {
      if (YearRecapDialog.available(app) && (recapDialog == null || !recapDialog.isShowing()))
        recapDialog = YearRecapDialog.open(this, app);
    });
    refreshRecapSeason();
  }

  private void refreshRecapSeason() {
    boolean visible = YearRecapDialog.available(app);
    if (recapEntry != null) recapEntry.setVisibility(visible ? View.VISIBLE : View.GONE);
    if (!visible && recapDialog != null) recapDialog.dismiss();
    handler.removeCallbacks(recapClock);
    if (resumed) {
      java.time.ZonedDateTime now = java.time.ZonedDateTime.now();
      java.time.ZonedDateTime midnight = now.toLocalDate().plusDays(1).atStartOfDay(now.getZone());
      handler.postDelayed(recapClock, java.time.Duration.between(now, midnight).toMillis() + 20);
    }
  }

  private void comfortSettings() {
    LinearLayout box = new LinearLayout(this);
    box.setOrientation(LinearLayout.VERTICAL);
    box.setPadding(dp(24), dp(12), dp(24), dp(16));
    ScrollView scroll = new ScrollView(this); scroll.addView(box);
    TextView intro = label(isRu() ? "Настройки для этого устройства" : "Settings for this device", 13);
    intro.setAlpha(.65f); box.addView(intro);
    TextView volume = label("", 16); volume.setPadding(0, dp(22), 0, dp(6)); box.addView(volume);
    SeekBar limit = new SeekBar(this); if (CarbonSurface.enabled(this)) CarbonSurface.style(limit); limit.setMax(15);
    limit.setProgress((Math.max(25, Math.min(100, app.prefs.getInt("volumeLimit", 100))) - 25) / 5);
    volume.setText((isRu() ? "Предел громкости · " : "Volume ceiling · ") + (25 + limit.getProgress() * 5) + "%");
    limit.setContentDescription(isRu() ? "Предел громкости плеера" : "Player volume ceiling");
    box.addView(limit);
    limit.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
      public void onProgressChanged(SeekBar view, int progress, boolean user) {
        int value = 25 + progress * 5;
        volume.setText((isRu() ? "Предел громкости · " : "Volume ceiling · ") + value + "%");
        if (user) {
          app.prefs.edit().putInt("volumeLimit", value).apply();
          if (app.service != null) app.service.player.setVolume(value / 100f);
        }
      }
      public void onStartTrackingTouch(SeekBar view) {}
      public void onStopTrackingTouch(SeekBar view) {}
    });
    TextView hint = label(isRu() ? "Громкость внутри PAIN. Системная громкость не меняется." : "Volume inside PAIN. System volume stays unchanged.", 13);
    hint.setAlpha(.65f); box.addView(hint);
    comfortToggle(box, isRu() ? "Меньше движения" : "Reduced motion",
        isRu() ? "Без вращения диска и анимированных переходов." : "No spinning disc or animated transitions.",
        !app.prefs.getBoolean("motion", true), enabled -> {
          app.prefs.edit().putBoolean("motion", !enabled).apply(); updatePlayback();
        });
    comfortToggle(box, isRu() ? "Итоги года" : "Year in music",
        isRu() ? "Показывать кнопку с персональными плакатами в декабре." : "Show your personal music posters in December.",
        app.prefs.getBoolean("yearRecap", true), enabled -> {
          app.prefs.edit().putBoolean("yearRecap", enabled).apply(); refreshRecapSeason();
        });
    comfortToggle(box, isRu() ? "Сохранять историю" : "Save listening history",
        isRu() ? "Когда выключено, новые прослушивания и пропуски не влияют на статистику и вкус. Прежняя история и лайки остаются."
            : "When off, new listens and skips do not affect statistics or taste. Existing history and likes stay.",
        app.prefs.getBoolean("history", true), enabled -> {
          if (app.service != null) app.service.checkpoint();
          app.prefs.edit().putBoolean("history", enabled).apply();
          if (app.service != null) app.service.resetTracking();
        });
    new AlertDialog.Builder(this).setTitle(isRu() ? "Для себя" : "Everyday comfort")
        .setView(scroll).setPositiveButton(isRu() ? "Готово" : "Done", null).show();
  }

  private void comfortToggle(LinearLayout box, String title, String hint, boolean checked,
      java.util.function.Consumer<Boolean> change) {
    LinearLayout row = new LinearLayout(this); row.setGravity(Gravity.CENTER_VERTICAL);
    row.setPadding(0, dp(22), 0, dp(6));
    TextView caption = label(title, 16);
    row.addView(caption, new LinearLayout.LayoutParams(0, -2, 1));
    Switch toggle = new Switch(this); if (CarbonSurface.enabled(this)) CarbonSurface.style(toggle); toggle.setChecked(checked); toggle.setContentDescription(title);
    toggle.setMinHeight(dp(48)); row.addView(toggle); box.addView(row);
    row.setOnClickListener(v -> toggle.setChecked(!toggle.isChecked()));
    toggle.setOnCheckedChangeListener((v, enabled) -> change.accept(enabled));
    TextView description = label(hint, 13); description.setAlpha(.65f); box.addView(description);
  }

  private void advanced() {
    String[] names = {
      "Скорость воспроизведения",
      "Пропуск тишины: " + state("skipSilence", false),
      "История: " + state("history", true),
      "Таймер сна",
      "Эквалайзер",
      "Экспорт библиотеки и истории",
      "Очистить историю прослушивания",
      "О приложении",
      "Smart DJ и вайбы",
      isRu() ? "Для себя · громкость, движение, история" : "Everyday comfort · volume, motion, history"
    };
    new PainMenu(this)
        .setTitle("Дополнительно")
        .setItems(
            names,
            (d, i) -> {
              switch (i) {
                case 0:
                  speedDialog();
                  break;
                case 1:
                  flip("skipSilence", false);
                  if (app.service != null) app.service.applyPreferences();
                  break;
                case 2:
                  if (app.service != null) app.service.checkpoint();
                  flip("history", true);
                  if (app.service != null) app.service.resetTracking();
                  toast("История: " + state("history", true));
                  break;
                case 3:
                  sleepDialog();
                  break;
                case 4:
                  equalizer();
                  break;
                case 5:
                  Intent save =
                      new Intent(Intent.ACTION_CREATE_DOCUMENT)
                          .setType("application/json")
                          .addCategory(Intent.CATEGORY_OPENABLE)
                          .putExtra(Intent.EXTRA_TITLE, "mono-local-" + LocalDate.now() + ".json");
                  startActivityForResult(save, EXPORT);
                  break;
                case 6:
                  new AlertDialog.Builder(this)
                      .setTitle("Удалить историю прослушивания?")
                      .setMessage(
                          "Музыка, избранное, тексты и плейлисты останутся. Это действие нельзя"
                              + " отменить.")
                      .setPositiveButton(
                          "Удалить",
                          (dd, w) -> {
                            if (app.service != null) app.service.resetTracking();
                            app.io.execute(
                                () -> {
                                  app.repo.clearHistory();
                                  app.refreshStats();
                                });
                          })
                      .setNegativeButton("Отмена", null)
                      .show();
                  break;
                case 7:
                  info(
                      "PAIN · " + BuildConfig.VERSION_NAME,
                      "Локальный музыкальный плеер для телефона и ПК.\n\n"
                          + "Smart DJ учитывает звучание, прослушивания, лайки и пропуски. "
                          + "Анализ работает на устройстве.\n\n"
                          + "Библиотека, история, избранное и аудиопрофили синхронизируются по Wi-Fi. "
                          + "Проверка обновлений обращается к GitHub.");
                  break;
                case 8:
                  smartDjMenu();
                  break;
                case 9:
                  comfortSettings();
                  break;
              }
            })
        .show();
  }

  private void rangeDialog() {
    String[] titles = {"Сегодня", "7 дней", "30 дней", "Этот год", "Всё время"};
    new PainMenu(this)
        .setTitle("Statistics range")
        .setItems(
            titles,
            (d, i) -> {
              LocalDate now = LocalDate.now();
              rangeStart =
                  switch (i) {
                    case 0 -> now.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli();
                    case 1 ->
                        now.minusDays(6)
                            .atStartOfDay(ZoneId.systemDefault())
                            .toInstant()
                            .toEpochMilli();
                    case 2 ->
                        now.minusDays(29)
                            .atStartOfDay(ZoneId.systemDefault())
                            .toInstant()
                            .toEpochMilli();
                    case 3 ->
                        now.withDayOfYear(1)
                            .atStartOfDay(ZoneId.systemDefault())
                            .toInstant()
                            .toEpochMilli();
                    default -> 0;
                  };
              loadDetail();
            })
        .show();
  }

  private void loadDetail() {
    long from = rangeStart;
    app.io.execute(
        () -> {
          Repository.Stats s = app.repo.stats(from);
          app.main.post(
              () -> {
                if (page != 5 || scene == null || from != rangeStart) return;
                detail = s;
                bindDetail(s);
              });
        });
  }

  private final List<View> detailBars = new ArrayList<>();

  private void bindDetail(Repository.Stats s) {
    scene.text("9:80", rangeStart == 0 ? "Всё" : "С");
    scene.text(
        "9:81",
        rangeStart == 0
            ? "время"
            : Instant.ofEpochMilli(rangeStart)
                .atZone(ZoneId.systemDefault())
                .toLocalDate()
                .toString()
                .substring(5));
    scene.text("9:84", "" + (s.heard / 60000));
    scene.bounds("9:84", 40, 224, 83, 34);
    scene.size("9:84", s.heard / 60000 > 9999 ? 19 : 24);
    scene.text("9:88", "" + s.sessionCount);
    scene.text("9:92", "" + s.unique);
    int[] nameIds = {95, 99, 103, 107}, timeIds = {96, 100, 104, 108};
    List<Map.Entry<String, Long>> artists = new ArrayList<>(s.artists.entrySet());
    for (View v : detailBars) scene.removeView(v);
    detailBars.clear();
    for (int i = 0; i < 4; i++) {
      scene.text("9:" + nameIds[i], i < artists.size() ? artists.get(i).getKey() : "—");
      scene.bounds("9:" + nameIds[i], 24, 332 + i * 45, 260, 22);
      scene.text(
          "9:" + timeIds[i],
          i < artists.size() ? Repository.formatTime(artists.get(i).getValue()) : "—");
      scene.bounds("9:" + timeIds[i], 285, 332 + i * 45, 80, 22);
      View bar = new View(this);
      bar.setBackgroundColor(ink());
      float w =
          i < artists.size()
              ? 342f * artists.get(i).getValue() / Math.max(1, artists.get(0).getValue())
              : 0;
      scene.put(bar, 24, 354 + i * 45, w, 3);
      detailBars.add(bar);
    }
    scene.text("9:113", s.peak < 0 ? "—" : String.format(Locale.ROOT, "%02d:00", s.peak));
    scene.text("9:115", Repository.formatTime(s.average));
    scene.bounds("9:115", 151, 566, 95, 32);
    scene.size("9:115", 18);
    scene.text("9:117", Repository.formatTime(s.longest));
    scene.bounds("9:117", 256, 566, 102, 32);
    scene.size("9:117", 18);
    scene.text("9:119", "История и другие метрики");
    scene.bounds("9:119", 24, 670, 320, 20);
    String past = LocalDate.now().minusYears(1).toString();
    long listened = app.stats.days.getOrDefault(past, 0L);
    scene.text("9:121", listened > 0 ? "Год назад" : "Ваша история");
    scene.bounds("9:121", 42, 708, 260, 19);
    scene.text(
        "9:122", listened > 0 ? Repository.formatTime(listened) : "Метрики и дни прослушивания");
    scene.bounds("9:122", 42, 730, 285, 25);
  }

  private void moreStats() {
    app.music.call("insights",new JSONObject(),(data,error)->{
      if(isFinishing()||isDestroyed())return;
      if(data!=null)app.music.insights=data;
      showMoreStats();
    });
  }
  private void showMoreStats() {
    Repository.Stats s = detail == null ? app.stats : detail;
    List<String> rows = new ArrayList<>();
    rows.add(isRu()?"Топ-50 треков за выбранный период":"Top 50 songs in this period");
    rows.add(isRu()?"Топ-50 исполнителей за выбранный период":"Top 50 artists in this period");
    rows.add("Прослушано: " + Repository.formatTime(s.heard));
    rows.add("Уникальных треков: " + s.unique + "; исполнителей: " + s.artists.size());
    rows.add("Прослушиваний: " + s.qualified);
    rows.add("Дослушано: " + s.completed + "; ранних пропусков: " + s.early);
    rows.add("Повторов: " + s.replayed + "; новых треков: " + s.newPlays);
    rows.add("Сессий: " + s.sessionCount + "; в среднем: " + Repository.formatTime(s.average));
    rows.add("Самая длинная сессия: " + Repository.formatTime(s.longest));
    rows.add("Дней подряд: " + s.streak + "; рекорд: " + s.longestStreak);
    long known=s.counts.keySet().stream().filter(id->app.track(id)!=null).count();
    rows.add("Изучено в библиотеке: " + percent(known, app.tracks.size()));
    JSONObject extra=app.music.insights;
    if(extra.has("discoveries")){
      rows.add("Открытий за 30 дней: "+extra.optInt("discoveries"));
      rows.add("К скольким открытиям вернулись в другой день: "+extra.optInt("retained"));
      rows.add("Вне избранного за всё время: "+percent(extra.optLong("outsideFavorites"),extra.optLong("knownTime"))+" времени");
      JSONObject ritual=extra.optJSONObject("ritual"),comeback=extra.optJSONObject("comeback"),record=extra.optJSONObject("record");
      if(ritual!=null){Track tr=app.track(ritual.optString("track"));if(tr!=null)rows.add("Ваш ритуал: "+tr.title+" — "+ritual.optInt("days")+" дней за 4 недели");}
      if(comeback!=null){Track tr=app.track(comeback.optString("track"));if(tr!=null)rows.add("Возвращение: "+tr.title+" после "+comeback.optInt("days")+" дней");}
      if(record!=null)rows.add("Рекорд дня за всё время: "+record.optString("day")+" — "+Repository.formatTime(record.optLong("ms")));
    }
    rows.add("Любимые треки");
    s.trackMs.entrySet().stream()
        .sorted(Map.Entry.<String, Long>comparingByValue().reversed())
        .limit(10)
        .forEach(
            e -> {
              Track t = app.track(e.getKey());
              rows.add(
                  (t == null ? "Недоступный трек" : t.title)
                      + " · "
                      + Repository.formatTime(e.getValue()));
            });
    rows.add("Дни прослушивания");
    s.days.entrySet().stream()
        .sorted(Map.Entry.<String, Long>comparingByKey().reversed())
        .limit(31)
        .forEach(e -> rows.add(e.getKey() + " · " + Repository.formatTime(e.getValue())));
    new PainMenu(this)
        .setTitle("Ваши привычки")
        .setItems(rows.toArray(new String[0]), (dialog,index)->{if(index==0)topFifty(false);if(index==1)topFifty(true);})
        .setPositiveButton(
            "Как это считается",
            (d, w) ->
                info(
                    "Статистика",
                    "Время: только слышимое воспроизведение, без пауз, буферизации и перемотки.\n\n"
                        + "Прослушивание: минимум 30 секунд или половина короткого трека."
                        + " Завершение: услышано не менее 90% длительности.\n\n"
                        + "Сессия: перерыв менее 30 минут. День серии: минимум минута музыки. Пик:"
                        + " час по времени прослушивания.\n\n"
                        + "Новые треки: первые квалифицированные прослушивания. Повтор — отдельная"
                        + " метрика, она может пересекаться с завершёнными прослушиваниями.\n\n"
                        + "Данные сохраняются каждые 5 секунд и при паузе. При аварийном завершении"
                        + " возможна потеря последних 5 секунд."))
        .setNegativeButton("Закрыть", null)
        .show();
  }

  private void topFifty(boolean artists){
    Repository.Stats s=detail==null?app.stats:detail;List<String> labels=new ArrayList<>();List<Track> songs=new ArrayList<>();
    if(artists){s.artists.entrySet().stream().sorted(Map.Entry.<String,Long>comparingByValue().reversed()).limit(50).forEach(e->labels.add((labels.size()+1)+". "+e.getKey()+" · "+Repository.formatTime(e.getValue())));}
    else{s.counts.entrySet().stream().sorted(Map.Entry.<String,Long>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey())).filter(e->app.track(e.getKey())!=null).limit(50).forEach(e->{Track t=app.track(e.getKey());songs.add(t);labels.add(songs.size()+". "+t.title+" — "+t.artist+" · "+e.getValue());});}
    if(labels.isEmpty()){toast(isRu()?"За этот период пока нет данных":"No listening in this period yet");return;}
    new PainMenu(this).setTitle(artists?(isRu()?"Топ-50 исполнителей":"Top 50 artists"):(isRu()?"Топ-50 треков":"Top 50 songs")).setItems(labels.toArray(new String[0]),(d,i)->{if(!artists)play(songs,i);}).setNegativeButton(isRu()?"Закрыть":"Close",null).show();
  }

  private void trackInfo(Track track){
    app.io.execute(()->{String text=track.artist+"\n"+track.album+"\n"+time(track.duration)+"\n\n"+(isRu()?"Прослушиваний: ":"Listens: ")+app.stats.counts.getOrDefault(track.id,0L);
      try{JSONObject record=app.companion.info(track);if(record!=null){JSONObject data=record.getJSONObject("data");JSONArray names=data.optJSONArray("names");if(names!=null){List<String> genres=new ArrayList<>();for(int i=0;i<names.length();i++)genres.add(names.getString(i));text+="\n\n"+(isRu()?"Жанры: ":"Genres: ")+String.join(", ",genres);}JSONObject source=data.optJSONObject("source");if(source!=null)text+="\n"+source.optString("url");}}catch(Exception ignored){}
      String body=text;app.main.post(()->{if(!isFinishing())info(track.title,body);});
    });
  }

  private void momentMenu(Track track){
    double position=player==null?0:player.getCurrentPosition()/1000.0;
    app.io.execute(()->{Double saved=null;try{saved=app.companion.moment(track);}catch(Exception ignored){}Double point=saved;
      app.main.post(()->{if(isFinishing())return;new PainMenu(this).setTitle(isRu()?"Любимый момент":"Favorite moment").setItems(new String[]{isRu()?"Сохранить текущий момент":"Save current moment",(isRu()?"Перейти к моменту":"Go to moment")+(point==null?" —": " · "+time(Math.round(point*1000))),isRu()?"Убрать отметку":"Remove marker"},(d,index)->{
        if(index==1){if(point!=null&&current()!=null&&current().id.equals(track.id)&&player!=null)player.seekTo(Math.round(point*1000));return;}
        app.io.execute(()->{try{if(index==0)app.companion.saveMoment(track,Math.round(position*10)/10.0);else app.companion.removeMoment(track);app.main.post(()->toast(index==0?(isRu()?"Отметка сохранена":"Marker saved"):(isRu()?"Отметка удалена":"Marker removed")));}catch(Exception ignored){}});
      }).setNegativeButton(isRu()?"Закрыть":"Close",null).show();});
    });
  }

  private void loadLyrics() {
    Track t = current();
    if (t == null) {
      lyricTrack = "";
      lyricBody = "";
      lyrics = List.of();
      updateLyrics();
      return;
    }
    if (lyricLoading || lyricTrack.equals(t.id)) {
      updateLyrics();
      return;
    }
    lyricLoading = true;
    String id = t.id;
    app.io.execute(
        () -> {
          String body = app.repo.lyrics(id);
          int offset = app.repo.offset(id);
          List<Lrc.Line> parsed = Lrc.parse(body);
          if(!app.repo.hasLyrics(id))app.lyricsLookup.fetch(t,false,saved->{if(saved&&!isFinishing()){lyricTrack="";loadLyrics();}});
          app.main.post(
              () -> {
                lyricLoading = false;
                Track now = current();
                if (now == null || !now.id.equals(id)) {
                  loadLyrics();
                  return;
                }
                lyricTrack = id;
                lyricBody = body;
                lyrics = parsed;
                lyricOffset = offset;
                lyricIndex = -2;
                updateLyrics();
              });
        });
  }

  private void updateLyrics() {
    if (scene == null || page != 7) return;
    long pos = player == null ? 0 : player.getCurrentPosition();
    int index = Lrc.active(lyrics, pos + lyricOffset);
    scene.text("22:60", (lyricOffset >= 0 ? "+" : "") + lyricOffset + " мс");
    scene.bounds("22:60", 252, 168, 96, 24);
    scene.text("22:73", lyrics.isEmpty() ? "—" : percent(Math.max(0, index + 1), lyrics.size()));
    scene.text("22:78", lyrics.isEmpty() ? "+" : "" + (Math.max(0, index) + 1));
    boolean focus = app.prefs.getBoolean("lineFocus", true);
    TextView prev = scene.texts.get("22:68"), next = scene.texts.get("22:75");
    if (prev != null) prev.setAlpha(focus ? .45f : 1);
    if (next != null) next.setAlpha(focus ? .55f : 1);
    if (lyrics.isEmpty()) {
      scene.text("22:67", "Ваш текст");
      scene.bounds("22:67", 54, 276, 220, 20);
      scene.text(
          "22:68",
          lyricBody.isBlank()
              ? "Добавьте текст к песне"
              : "Добавьте время строк для караоке");
      scene.bounds("22:68", 54, 296, 280, 48);
      scene.text("22:69", "Изменить текст");
      scene.bounds("22:69", 54, 354, 200, 20);
      scene.text("22:70", lyricBody.isBlank() ? "Твой голос.\nТвои слова." : lyricBody);
      scene.bounds("22:70", 54, 377, 280, 93);
      scene.size("22:70", lyricBody.isBlank() ? 32 : 22);
      scene.text("22:75", "Вставьте текст, импортируйте LRC\nили отметьте время строк.");
      scene.text("22:76", "");
      scene.text("22:74", "Локальное караоке");
      scene.bounds("22:74", 54, 500, 240, 20);
      return;
    }
    scene.text("22:67", index > 0 ? time(lyrics.get(index - 1).ms) : "Готово");
    scene.bounds("22:67", 54, 276, 200, 20);
    scene.text("22:68", index > 0 ? lyrics.get(index - 1).text : "");
    scene.bounds("22:68", 54, 296, 280, 46);
    scene.text("22:69", index >= 0 ? time(lyrics.get(index).ms) : "Вступление");
    scene.bounds("22:69", 54, 354, 200, 20);
    scene.text("22:70", index >= 0 ? lyrics.get(index).text : "…");
    scene.bounds("22:70", 54, 377, 280, 80);
    scene.size("22:70", app.prefs.getInt("lyricSize", 30));
    scene.text("22:74", "Далее");
    scene.text("22:75", index + 1 < lyrics.size() ? lyrics.get(index + 1).text : "");
    scene.bounds("22:75", 54, 522, 280, 46);
    scene.text("22:76", index + 2 < lyrics.size() ? lyrics.get(index + 2).text : "");
    scene.bounds("22:76", 54, 574, 280, 22);
  }

  private void lyricsMenu() {
    Track t = current();
    if (t == null) {
      openLibrary();
      return;
    }
    new PainMenu(this)
        .setTitle("Текст песни: " + t.title)
        .setItems(
            new String[] {
              "Изменить или вставить текст", "Импорт LRC", "Привязать строки ко времени", "Сдвиг текста", "Экспорт LRC", "Найти текст и тайминги", "Автопоиск текста: "+state("onlineLyrics",true), "Источники текста…"
            },
            (d, i) -> {
              switch (i) {
                case 0:
                  editLyrics();
                  break;
                case 1:
                  importLyricTrack = t.id;
                  Intent pick =
                      new Intent(Intent.ACTION_OPEN_DOCUMENT)
                          .setType("*/*")
                          .addCategory(Intent.CATEGORY_OPENABLE);
                  startActivityForResult(pick, LRC_FILE);
                  break;
                case 2:
                  timeLyrics();
                  break;
                case 3:
                  offsetDialog();
                  break;
                case 4:
                  exportBody = lyricBody;
                  startActivityForResult(
                      new Intent(Intent.ACTION_CREATE_DOCUMENT)
                          .setType("text/plain")
                          .addCategory(Intent.CATEGORY_OPENABLE)
                          .putExtra(
                              Intent.EXTRA_TITLE, t.title.replaceAll("[/\\\\]", "_") + ".lrc"),
                      EXPORT_LRC);
                  break;
                case 5:
                  toast("Ищем текст и тайминги…");app.lyricsLookup.fetch(t,true,saved->{if(isFinishing())return;if(saved){lyricTrack="";loadLyrics();toast("Текст сохранён");}else toast("Нового текста нет; ваши правки сохранены.");});
                  break;
                case 6:
                  app.lyricsLookup.enabled(!app.prefs.getBoolean("onlineLyrics",true));
                  break;
                case 7:
                  String[] modes={"auto","regional","primary"};
                  new PainMenu(this).setTitle("Источники текста").setSingleChoiceItems(new String[]{"Автоматически: LRCLIB → KuGou","Сначала запасной (без VPN)","Только LRCLIB"},Arrays.asList(modes).indexOf(app.lyricsLookup.mode()),(dialog,choice)->{app.lyricsLookup.mode(modes[choice]);dialog.dismiss();toast("Источник изменён. Можно повторить поиск текста.");}).setNegativeButton("Закрыть",null).show();
                  break;
              }
            })
        .show();
  }

  private void editLyrics() {
    Track t = current();
    if (t == null) return;
    EditText text = input("[00:12.00] Первая строка\n[00:16.50] Следующая строка", lyricBody);
    text.setMinLines(8);
    text.setMaxLines(16);
    text.setGravity(Gravity.TOP);
    text.setTextSize(15);
    text.setSelectAllOnFocus(false);
    new AlertDialog.Builder(this)
        .setTitle("Ваш текст")
        .setMessage(
            "Обычный текст или LRC с временем строк. Сохраняется только на этом устройстве.")
        .setView(text)
        .setPositiveButton(
            "Сохранить", (d, w) -> saveLyrics(t.id, text.getText().toString(), lyricOffset))
        .setNegativeButton("Отмена", null)
        .show();
  }

  private void saveLyrics(String id, String body, int offset) {
    app.io.execute(
        () -> {
          app.repo.saveLyrics(id, body, offset);
          app.main.post(
              () -> {
                lyricTrack = "";
                loadLyrics();
                toast("Текст сохранён");
              });
        });
  }

  private void offsetDialog() {
    Track t = current();
    if (t == null) return;
    slider(
        "Сдвиг в мс (плюс — текст раньше)",
        -5000,
        5000,
        lyricOffset,
        value -> saveLyrics(t.id, lyricBody, value));
  }

  private void lyricSize(int delta) {
    int size = Math.max(18, Math.min(36, app.prefs.getInt("lyricSize", 30) + delta));
    app.prefs.edit().putInt("lyricSize", size).apply();
    updateLyrics();
  }

  private void timeLyrics() {
    Track track = current();
    if (track == null) return;
    List<String> raw = new ArrayList<>();
    for (String line : lyricBody.split("\\r?\\n")) {
      String clean = line.replaceAll("\\[[^]]*\\]", "").trim();
      if (!clean.isEmpty()) raw.add(clean);
    }
    if (raw.isEmpty()) {
      editLyrics();
      return;
    }
    LinearLayout box = new LinearLayout(this);
    box.setOrientation(LinearLayout.VERTICAL);
    box.setPadding(dp(24), dp(16), dp(24), dp(16));
    TextView text = label(raw.get(0), 22);
    text.setMinHeight(dp(100));
    box.addView(text);
    Button mark = new Button(this);
    mark.setText("Отметить строку сейчас");
    box.addView(mark);
    Button control = new Button(this);
    control.setText("Воспроизвести или приостановить");
    control.setOnClickListener(v -> toggle());
    box.addView(control);
    int[] index = {0};
    List<String> timed = new ArrayList<>();
    AlertDialog dialog =
        new AlertDialog.Builder(this)
            .setTitle("Синхронизация: " + track.title)
            .setMessage(
                "Запустите музыку. Нажимайте кнопку в начале каждой строки. Время можно"
                    + " отредактировать позже.")
            .setView(box)
            .setPositiveButton("Сохранить", null)
            .setNeutralButton("Сначала", null)
            .setNegativeButton("Отмена", null)
            .create();
    mark.setOnClickListener(
        v -> {
          Track now = current();
          if (now == null || !now.id.equals(track.id)) {
            toast("Трек сменился. Вернитесь к исходной песне.");
            return;
          }
          if (index[0] >= raw.size()) return;
          timed.add(Lrc.stamp(player.getCurrentPosition()) + raw.get(index[0]));
          index[0]++;
          text.setText(index[0] < raw.size() ? raw.get(index[0]) : "Все строки размечены");
          mark.setEnabled(index[0] < raw.size());
        });
    dialog.setOnShowListener(
        v -> {
          dialog
              .getButton(-1)
              .setOnClickListener(
                  b -> {
                    if (index[0] != raw.size()) {
                      toast("Отметьте все строки: " + index[0] + " / " + raw.size());
                      return;
                    }
                    saveLyrics(track.id, String.join("\n", timed), 0);
                    dialog.dismiss();
                  });
          dialog
              .getButton(-3)
              .setOnClickListener(
                  b -> {
                    index[0] = 0;
                    timed.clear();
                    text.setText(raw.get(0));
                    mark.setEnabled(true);
                    if (player != null) player.seekTo(0);
                  });
        });
    dialog.show();
  }

  @Override
  public void onActivityResult(int code, int result, Intent data) {
    super.onActivityResult(code, result, data);
    if (code == YearRecapDialog.SAVE_PNG) {
      YearRecapDialog.finishSave(this, app, result == RESULT_OK && data != null ? data.getData() : null);
      return;
    }
    if (result != RESULT_OK || data == null) return;
    Uri uri = data.getData();
    if(code==WALLPAPER&&uri!=null){saveWallpaper(uri);return;}
    if (code == AUDIO_FILES) {
      List<Uri> uris = new ArrayList<>();
      if (data.getClipData() != null)
        for (int i = 0; i < data.getClipData().getItemCount(); i++)
          uris.add(data.getClipData().getItemAt(i).getUri());
      else if (uri != null) uris.add(uri);
      for (Uri u : uris)
        try {
          getContentResolver()
              .takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (SecurityException ignored) {
        }
      app.io.execute(
          () -> {
            int count = 0;
            String error = "";
            for (Uri u : uris)
              try {
                app.repo.importUri(u);
                count++;
              } catch (Exception e) {
                error = e.getMessage();
              }
            int n = count;
            String err = error;
            app.refresh();
            app.main.post(
                () -> {
                  toast("Добавлено: " + n + (err.isEmpty() ? "" : " · Ошибка: " + err));
                });
          });
    } else if (uri != null && code == LRC_FILE) {
      String id = importLyricTrack;
      app.io.execute(
          () -> {
            try (java.io.InputStream in = getContentResolver().openInputStream(uri)) {
              byte[] bytes = Io.read(in, 512 * 1024);
              if (bytes.length > 512 * 1024)
                throw new IllegalArgumentException("Файл больше 512 КБ");
              String text =
                  new String(bytes, java.nio.charset.StandardCharsets.UTF_8).replace("\ufeff", "");
              app.repo.saveLyrics(id, text, 0);
              app.main.post(
                  () -> {
                    lyricTrack = "";
                    loadLyrics();
                    toast("Текст импортирован");
                  });
            } catch (Exception e) {
              app.main.post(() -> toast("Не удалось прочитать LRC: " + e.getMessage()));
            }
          });
    } else if (uri != null && (code == EXPORT || code == EXPORT_LRC)) {
      if (app.service != null) app.service.checkpoint();
      String lyricsToExport = exportBody;
      app.io.execute(
          () -> {
            try (java.io.OutputStream out = getContentResolver().openOutputStream(uri, "wt")) {
              String text = code == EXPORT ? app.repo.exportJson() : lyricsToExport;
              out.write(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
              app.main.post(() -> toast("Экспорт сохранён"));
            } catch (Exception e) {
              app.main.post(() -> toast("Ошибка экспорта: " + e.getMessage()));
            }
          });
    }
  }
}
