package com.quickmap;

import static javax.swing.SwingUtilities.*;

import java.awt.*;
import java.awt.event.*;
import javax.swing.*;
import javax.swing.plaf.*;
import javax.swing.text.*;
import net.runelite.api.Client;

/**
 * Persistent map host owned by RuneLite's window. It stays sharp at any game scale.
 * All mutations run on Swing's event thread. Hiding the owner only suspends display.
 */
class BigWindow {
    static final int EDGE = 7, TOP = 9, BOTTOM = 9;
    static final Color FRAME = new Color(0x473d30);

    final Client client;
    final MapScreen screen;
    final MapResize resize = new MapResize(this);
    MapLayout layout;
    private boolean disposed, firstShow = true;
    JWindow window;
    /** Fullscreen was opened from the floating map, so its button goes back there. */
    boolean returnToMap;
    boolean floating;
    Canvas watchedCanvas;
    Window watchedFrame;
    /** The client's globe and key listeners can read these without touching Swing from another thread. */
    volatile boolean canOpen, visible, opened;
    MapShortcuts shortcuts;
    /** Focusable while another program is active: the next click decides where the keys go (see FirstClick). */
    boolean fromOutside;
    final ComponentListener follower = new ComponentAdapter() {
        @Override public void componentMoved(ComponentEvent e) { place(); }
        @Override public void componentResized(ComponentEvent e) { place(); }
        @Override public void componentHidden(ComponentEvent e) { suspend(); }
        @Override public void componentShown(ComponentEvent e) { invokeLater(BigWindow.this::place); }
    };
    /** The client window going active or not: see followGame. */
    final WindowAdapter gameFocus = new WindowAdapter() {
        @Override public void windowIconified(WindowEvent e) { suspend(); }
        @Override public void windowDeiconified(WindowEvent e) { invokeLater(BigWindow.this::place); }

        public void windowActivated(WindowEvent e) {
            invokeLater(BigWindow.this::followGame);
        }

        public void windowDeactivated(WindowEvent e) {
            invokeLater(BigWindow.this::followGame);
        }
    };

    BigWindow(Client client, MapScreen screen) {
        this.client = client;
        this.screen = screen;
        screen.view.windowControls = this;
        screen.revalidate();
        screen.view.addMouseListener(new MouseAdapter() {
            public void mouseReleased(MouseEvent e) {
                invokeLater(BigWindow.this::giveKeysBack);
            }
        });
    }

    boolean isOpen() {
        return window != null && window.isVisible();
    }

    void setHostBounds(Rectangle screenBounds) {
        if (!window.getBounds().equals(screenBounds)) window.setBounds(screenBounds);
        window.validate();
    }

    static boolean menuOpen() {
        return MenuSelectionManager.defaultManager().getSelectedPath().length > 0;
    }

    static Rectangle onScreen(Component c) {
        return new Rectangle(c.getLocationOnScreen(), c.getSize());
    }

    /** Null temporarily suspends the map while OSRS changes layout, loads, or logs out. */
    void sync(MapLayout next) {
        if (disposed) return;
        layout = next;
        // A map opened on demand must not reopen over the next session.
        if (next == null) endPresentation();
        open();
    }

    void open() {
        if (disposed) {
            return;
        }
        Canvas canvas = client.getCanvas();
        if (canvas == null || layout == null) {
            suspend();
            if (canvas == null) unwatch();
            return;
        }
        Window owner = getWindowAncestor(canvas);
        if (canvas != watchedCanvas || owner != watchedFrame) {
            if (window != null && window.getOwner() != owner) {
                suspend();
                window.dispose();
                window = null;
            }
            watch(canvas);
        }
        place();
    }

    private void createWindow() {
        window = new JWindow(watchedFrame);
        window.setType(Window.Type.UTILITY);
        window.setAutoRequestFocus(false);
        window.setFocusableWindowState(false);
        window.addComponentListener(new ComponentAdapter() {
            @Override public void componentHidden(ComponentEvent e) { refresh(e); }
            @Override public void componentShown(ComponentEvent e) { refresh(e); }

            private void refresh(ComponentEvent e) {
                if (e.getComponent() == window) {
                    visible = !disposed && canOpen && window.isShowing();
                }
            }
        });
        window.addWindowFocusListener(new WindowAdapter() {
            @Override public void windowLostFocus(WindowEvent e) {
                e.getWindow().setFocusableWindowState(false);
            }
        });
        window.setContentPane(new JLayer<>(frame(), new FirstClick()));
        // Also cover a window focus transfer where the focus owner is the root pane itself.
        window.getRootPane().registerKeyboardAction(e -> escape(), KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
            JComponent.WHEN_IN_FOCUSED_WINDOW);
    }

    private void suspend() {
        canOpen = false;
        hideWindow();
    }

    /** A closed but usable map retains its canvas observer, route and current view. */
    private void hideWindow() {
        resize.clear();
        visible = false;
        fromOutside = false;
        if (!isOpen()) return;
        Canvas canvas = watchedCanvas;
        boolean returnFocus = canOpen && window.isFocused();
        window.setFocusableWindowState(false);
        window.setVisible(false);
        if (returnFocus && canvas != null) {
            // Let Swing complete the owner transfer before returning the keys to the game.
            invokeLater(() -> {
                if (canOpen && !isOpen() && canvas == watchedCanvas && canvas.isShowing()
                    && watchedFrame != null && watchedFrame.isActive()) {
                    canvas.requestFocusInWindow();
                }
            });
        }
    }

    /** A window that the player can move and resize. */
    boolean movable() {
        return layout != null && layout.movable && opened && floating;
    }

    void openDefault() {
        if (screen.config.fullScreenDefault()) expand();
        else openFloating();
    }

    void openFloating() {
        openLarge(true, false);
    }

    void expand() {
        openLarge(false, false);
    }

    /** The fullscreen button. The globe and the hotkey open fullscreen directly instead. */
    void expandFromMap() {
        openLarge(false, floating);
    }

    /** A change of surface preserves the selected chart, center and zoom. */
    private void openLarge(boolean asFloating, boolean fromMap) {
        // Both globe entries, the hotkey and the fullscreen preference share this path.
        if (disposed || opened && floating == asFloating) return;
        if (client != null && currentCanvas() == null) {
            suspend();
            return;
        }
        if (!opened) screen.view.browseOnExpand();
        returnToMap = fromMap;
        floating = asFloating;
        opened = true;
        updatePresentation();
    }

    private void endPresentation() {
        opened = floating = returnToMap = false;
        // The next look at the map starts clean.
        if (screen.icons.chosen != null) screen.choose((String) null);
    }

    /**
     * Closing the map restores player tracking and the configured zoom. Keep the route.
     * Canvas Escape is forwarded by the plugin only while expanded. Escape originating in
     * this window can additionally dismiss transient map controls in a map panel.
     */
    boolean escape() {
        if (disposed) {
            return false;
        }
        boolean changed = opened || screen.icons.isVisible() || screen.resultsShown()
            || !screen.search.getText().isEmpty() || screen.view.selected() != null;
        MenuSelectionManager manager = MenuSelectionManager.defaultManager();
        MenuElement[] path = manager.getSelectedPath();
        if (path.length > 0 && path[0] instanceof JPopupMenu) {
            Component invoker = ((JPopupMenu) path[0]).getInvoker();
            if (invoker != null && isDescendingFrom(invoker, screen)) {
                manager.clearSelectedPath();
                changed = true;
            }
        }
        if (changed) {
            screen.search.setText("");
            screen.clearSearch();
            screen.view.select(null);
            if (screen.icons.isVisible()) screen.showIcons(false);
        }
        // Stop pending suggestions after clearing the fields and return text focus to the game.
        screen.bar.releaseSearch();
        if (opened) {
            toggle();
        }
        return changed;
    }

    void toggle() {
        if (disposed) {
            return;
        }
        if (!opened) {
            expand();
            return;
        }
        endPresentation();
        screen.view.centerOnPlayer();
        updatePresentation();
    }

    private void updatePresentation() {
        screen.bar.sync();
        screen.revalidate();
        place();
        screen.repaint();
    }

    /** Only text entry needs the keyboard. */
    static void typable(JTextComponent field) {
        // Hand focus back to the client after a search or cancellation.
        field.addKeyListener(new KeyAdapter() {
            @Override public void keyReleased(KeyEvent e) {
                if (e.getKeyCode() == KeyEvent.VK_ENTER || e.getKeyCode() == KeyEvent.VK_ESCAPE) {
                    Window host = getWindowAncestor(field);
                    if (host instanceof JWindow) {
                        invokeLater(() -> {
                            if (host.isFocused() && !menuOpen()) {
                                host.setFocusableWindowState(false);
                            }
                        });
                    }
                }
            }
        });
        field.addMouseListener(new MouseAdapter() {
            public void mousePressed(MouseEvent e) {
                Window host = getWindowAncestor(field);
                if (host != null && !host.getFocusableWindowState()) {
                    host.setFocusableWindowState(true);
                    invokeLater(field::requestFocus);
                }
            }
        });
    }

    /**
     * While the game is not active (another program is), the map is focusable, so a click on it makes this program
     * active again; giveKeysBack then hands the keyboard to the game.
     */
    void followGame() {
        Window frame = watchedFrame;
        if (window != null && frame != null && !window.isFocused()) {
            fromOutside = !frame.isActive();
            window.setFocusableWindowState(fromOutside && isOpen());
        }
    }

    /**
     * The first click from another program, on a button, a panel or the frame as on the map: the keys go back
     * to the game, or the window's first field would keep them; on a text field they stay, to type.
     */
    class FirstClick extends LayerUI<JComponent> {
        public void installUI(JComponent c) {
            super.installUI(c);
            ((JLayer<?>) c).setLayerEventMask(AWTEvent.MOUSE_EVENT_MASK | AWTEvent.KEY_EVENT_MASK);
        }

        @Override public void uninstallUI(JComponent c) {
            ((JLayer<?>) c).setLayerEventMask(0);
            super.uninstallUI(c);
        }

        /** A focused search field, filter or spinner receives keys instead of RuneLite's canvas. */
        @Override protected void processKeyEvent(KeyEvent e, JLayer<? extends JComponent> layer) {
            if (shortcuts != null) shortcuts.mapKey(e);
            if (e.getID() == KeyEvent.KEY_PRESSED && e.getKeyCode() == KeyEvent.VK_ESCAPE && !e.isConsumed()) {
                escape();
                e.consume();
            }
        }

        protected void processMouseEvent(MouseEvent e, JLayer<? extends JComponent> layer) {
            if (e.getID() == MouseEvent.MOUSE_RELEASED && fromOutside) {
                fromOutside = false;
                if (!(e.getComponent() instanceof JTextComponent)) {
                    invokeLater(BigWindow.this::giveKeysBack);
                }
            }
        }
    }

    /** After a click on the map itself, the keyboard goes back to the game. */
    void giveKeysBack() {
        Canvas canvas = watchedCanvas;
        // Open, and its window has the keyboard (its owner's last focused part gets it: setFocusableWindowState).
        if (isOpen() && window.isFocused() && !menuOpen() && canvas != null && canvas.isShowing()) {
            window.setFocusableWindowState(false);
        }
    }

    JPanel frame() {
        JPanel root = new JPanel(null) {
            @Override public void doLayout() {
                screen.setBounds(EDGE, TOP, getWidth() - 2 * EDGE, getHeight() - TOP - BOTTOM);
            }

            @Override protected void paintComponent(Graphics graphics) {
                super.paintComponent(graphics);
                paintFrame(graphics, getWidth(), getHeight());
                resize.paint(graphics, getWidth());
            }
        };
        root.setBackground(FRAME);
        root.add(screen);
        resize.attach(root);
        return root;
    }

    /** Two bevels with a recessed inner lip. Keep all ornamentation outside the terrain. */
    static void paintFrame(Graphics graphics, int w, int h) {
        Graphics2D g = (Graphics2D) graphics.create();
        GameSkin.frame(g, w, h, EDGE, TOP, BOTTOM);
        g.dispose();
    }

    /** The game canvas on the desktop, or null while it can't hold a map. */
    private Rectangle currentCanvas() {
        Canvas canvas = watchedCanvas;
        if (disposed || layout == null || canvas == null || !canvas.isShowing()
            || watchedFrame == null || !watchedFrame.isShowing() || watchedFrame instanceof Frame
            && ((((Frame) watchedFrame).getExtendedState() & Frame.ICONIFIED) != 0)) {
            return null;
        }
        Rectangle view = onScreen(canvas);
        return view.width < MapPlacement.MIN_WIDTH || view.height < MapPlacement.MIN_HEIGHT ? null : view;
    }

    void place() {
        Rectangle view = currentCanvas();
        if (view == null) {
            suspend();
            return;
        }
        canOpen = true;
        if (!opened) {
            hideWindow();
            return;
        }
        Rectangle bounds = floating ? MapPlacement.physical(layout.area, layout.canvas, view) : view;
        if (bounds == null) {
            suspend();
            return;
        }
        if (movable()) bounds = resize.place(view, bounds);
        else resize.clear();
        if (window == null) createWindow();
        if (firstShow) {
            // Lay out the correct column before the first frame becomes visible.
            firstShow = false;
            screen.opened();
        }
        setHostBounds(bounds);
        if (!isOpen()) {
            window.setVisible(true);
            visible = window.isShowing();
            invokeLater(this::place);
        }
    }

    void watch(Canvas canvas) {
        if (canvas == watchedCanvas && getWindowAncestor(canvas) == watchedFrame) {
            return;
        }
        unwatch();
        watchedCanvas = canvas;
        canvas.addComponentListener(follower);
        watchedFrame = getWindowAncestor(canvas);
        if (watchedFrame != null) {
            watchedFrame.addComponentListener(follower);
            watchedFrame.addWindowListener(gameFocus);
        }
    }

    void unwatch() {
        if (watchedCanvas != null) {
            watchedCanvas.removeComponentListener(follower);
        }
        if (watchedFrame != null) {
            watchedFrame.removeComponentListener(follower);
            watchedFrame.removeWindowListener(gameFocus);
        }
        watchedCanvas = null;
        watchedFrame = null;
    }

    void dispose() {
        disposed = true;
        shortcuts = null;
        endPresentation();
        suspend();
        unwatch();
        if (window != null) {
            window.dispose();
            window = null;
        }
    }
}
