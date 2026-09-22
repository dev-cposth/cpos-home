package com.android.launcher3.views;

import android.animation.ValueAnimator;
import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;

import androidx.core.graphics.ColorUtils;

import com.android.launcher3.BubbleTextView;
import com.android.launcher3.Launcher;
import com.android.launcher3.Utilities;
import com.android.launcher3.icons.FastBitmapDrawable;
import com.android.launcher3.model.data.ItemInfo;
import com.android.launcher3.model.data.ItemInfoWithIcon;

/**
 * The splash the launcher draws itself while an app opens. These devices show no starting window
 * of their own, and the system's launch animation only begins once the app has drawn its first
 * frame, so a heavy app leaves the home screen untouched for seconds with nothing to show that
 * anything was tapped. The icon that was tapped grows to the middle of the app's own splash colour
 * instead, and stays there until the app is in front.
 */
public class LaunchSplash extends View {

    /** How long the icon takes to grow into place, in milliseconds */
    private static final int GROW_MS = 220;
    /** How far into the growing the background has finished fading in */
    private static final float BACKGROUND_FRACTION = 0.35f;
    /** How much of the display's shorter side the grown icon takes, as a splash screen's does */
    private static final float ICON_FRACTION = 0.22f;
    /** When an app that never comes to the front gets the home screen back, in milliseconds */
    private static final long GIVE_UP_MS = 8000;
    /** Set by CPOS System while its tiled apps wait for one to be picked from the home screen */
    private static final String TILE_PICKING = "sys.cpos.tile.picking";
    private static final String PICKING = "1";

    /** The splash on screen, as only one app opens at a time */
    private static LaunchSplash sShowing;

    private final RectF from = new RectF();
    private final RectF to = new RectF();
    private final RectF at = new RectF();
    private final Rect bounds = new Rect();
    private final Drawable icon;
    private final int background;
    private float grown;

    private LaunchSplash(Context context, Drawable icon, int background) {
        super(context);
        this.icon = icon;
        this.background = background;
    }

    /** Covers the home screen with the splash of the app this view is opening, and answers it, or null for none */
    public static LaunchSplash show(Launcher launcher, View v, ItemInfo item, Intent intent) {
        hide(launcher);
        if (v == null || !(item instanceof ItemInfoWithIcon)) return null;
        ItemInfoWithIcon withIcon = (ItemInfoWithIcon) item;
        if (withIcon.bitmap == null || withIcon.bitmap.isNullOrLowRes()) return null;
        // An app picked into CPOS System's tiling opens in its pane, where the tiling draws its splash
        if (PICKING.equals(Utilities.getSystemProperty(TILE_PICKING, ""))) return null;

        LaunchSplash splash = new LaunchSplash(launcher, icon(launcher, intent, withIcon),
                background(launcher));
        BaseDragLayer<?> dragLayer = launcher.getDragLayer();
        if (v instanceof BubbleTextView) ((BubbleTextView) v).getIconBounds(splash.bounds);
        else splash.bounds.set(0, 0, v.getWidth(), v.getHeight());
        Utilities.getBoundsForViewInDragLayer(dragLayer, v, splash.bounds, true, null, splash.from);

        dragLayer.addView(splash, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        sShowing = splash;
        splash.grow();
        return splash;
    }

    /** Takes this splash down if it is still up, which the end of its app's opening does */
    public void dismiss() {
        if (sShowing != this) return;
        hide((Launcher) getContext());
    }

    /** Takes the splash down, which the app coming to the front does */
    public static void hide(Launcher launcher) {
        LaunchSplash splash = sShowing;
        sShowing = null;
        if (splash == null) return;
        splash.animate().cancel();
        if (splash.getParent() instanceof ViewGroup) {
            ((ViewGroup) splash.getParent()).removeView(splash);
        }
    }

    private void grow() {
        postDelayed(() -> {
            if (sShowing == this) hide((Launcher) getContext());
        }, GIVE_UP_MS);
        ValueAnimator growing = ValueAnimator.ofFloat(0, 1);
        growing.setDuration(GROW_MS);
        growing.setInterpolator(new DecelerateInterpolator());
        growing.addUpdateListener(animation -> {
            grown = (float) animation.getAnimatedValue();
            invalidate();
        });
        growing.start();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int side = Math.round(ICON_FRACTION * Math.min(getWidth(), getHeight()));
        to.set((getWidth() - side) / 2f, (getHeight() - side) / 2f,
                (getWidth() + side) / 2f, (getHeight() + side) / 2f);
        canvas.drawColor(ColorUtils.setAlphaComponent(background,
                Math.round(255 * Math.min(1, grown / BACKGROUND_FRACTION))));
        at.set(from.left + (to.left - from.left) * grown,
                from.top + (to.top - from.top) * grown,
                from.right + (to.right - from.right) * grown,
                from.bottom + (to.bottom - from.bottom) * grown);
        at.round(bounds);
        icon.setBounds(bounds);
        icon.draw(canvas);
    }

    /**
     * The app's own icon, which is drawn several times the size the home screen shows it at. The
     * icon the launcher has cached is made for that size and comes out of a growing blurred, so it
     * only stands in where the package manager has nothing to give.
     */
    private static Drawable icon(Context context, Intent intent, ItemInfoWithIcon item) {
        ComponentName component = intent == null ? null : intent.getComponent();
        if (component != null) {
            try {
                return context.getPackageManager().getActivityIcon(component);
            } catch (PackageManager.NameNotFoundException | RuntimeException e) {
                // The cached icon below will do
            }
        }
        return new FastBitmapDrawable(item.bitmap);
    }

    /**
     * White or black, as the device's theme is. The colours an app names for its own splash or its
     * windows are no measure: many are black behind a splash of their own, which would show here
     * as a black screen on a light device.
     */
    private static int background(Context context) {
        return (context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES ? Color.BLACK : Color.WHITE;
    }
}
