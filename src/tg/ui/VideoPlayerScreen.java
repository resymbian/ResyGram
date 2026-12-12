package tg.ui;

import javax.microedition.lcdui.Canvas;
import javax.microedition.lcdui.Command;
import javax.microedition.lcdui.CommandListener;
import javax.microedition.lcdui.Displayable;
import javax.microedition.lcdui.Font;
import javax.microedition.lcdui.Graphics;
import javax.microedition.media.Manager;
import javax.microedition.media.Player;
import javax.microedition.media.PlayerListener;
import javax.microedition.media.control.VideoControl;
import javax.microedition.media.control.VolumeControl;

/** In-app streaming video player using MMAPI VideoControl over local HTTP. */
public final class VideoPlayerScreen extends SoftKeyCanvas
        implements CommandListener, PlayerListener
{
    public interface Listener
    {
        void onVideoClose();
        void onVideoExternal(String url);
    }

    /** What the local server has delivered so far; lets the status say why. */
    public interface Progress
    {
        long bytesServed();
        String lastError();
    }

    /** Seconds without playback before the status stops saying "buffering". */
    private static final int STALL_SECONDS = 30;

    private final Font font = Font.getFont(
            Font.FACE_PROPORTIONAL, Font.STYLE_PLAIN, Font.SIZE_SMALL);
    private final Metrics metrics = new Metrics();
    private final String url;
    private final String title;
    private final Listener listener;
    private final Progress progress;
    private Theme theme;

    private final Command cmdExternal = new Command("External", Command.SCREEN, 1);
    private final Command cmdBack = new Command("Back", Command.BACK, 2);

    private volatile Player player;
    private volatile VideoControl videoControl;
    private volatile VolumeControl volumeControl;
    private volatile String status = "Buffering stream...";
    private volatile boolean playing;
    private volatile boolean closed;
    private volatile boolean failed;
    private int volume = 80;

    public VideoPlayerScreen(Theme theme, String url, String title,
                             Listener listener, Progress progress)
    {
        this.progress = progress;
        this.theme = theme == null ? Theme.byId(Theme.DARK) : theme;
        this.url = url;
        this.title = title == null ? "Video" : title;
        this.listener = listener;
        setSoftKeys(cmdBack, new Command[] { cmdExternal, cmdBack });
        setCommandListener(this);
    }

    public void start()
    {
        closed = false;
        status = "Buffering stream...";
        repaint();
        failed = false;
        new Thread(new Runnable()
        {
            public void run() { open(); }
        }).start();
        new Thread(new Runnable()
        {
            public void run() { watch(); }
        }).start();
    }

    /**
     * Keep the status honest while the player opens. createPlayer and realize
     * block with no way to report progress, so this reads what the local server
     * has actually sent: a number that moves means the stream is alive, a
     * number that does not says where to look.
     */
    private void watch()
    {
        int seconds = 0;
        while (!closed && !playing && !failed)
        {
            try { Thread.sleep(1000); } catch (InterruptedException ignored) { }
            if (closed || playing || failed) { return; }
            seconds++;
            long got = progress == null ? 0 : progress.bytesServed();
            String error = progress == null ? null : progress.lastError();
            if (error != null)
            {
                status = "Download failed (use External)";
            }
            else if (seconds >= STALL_SECONDS)
            {
                status = got == 0
                        ? "Player asked for no data (use External)"
                        : "Stalled at " + (got / 1024) + " KB (use External)";
            }
            else
            {
                status = got == 0 ? "Opening stream... " + seconds + "s"
                        : "Buffering... " + (got / 1024) + " KB";
            }
            repaint();
        }
    }

    private void open()
    {
        Player created = null;
        try
        {
            created = Manager.createPlayer(url);
            if (closed) { closePlayer(created); return; }
            created.addPlayerListener(this);
            created.realize();
            if (closed) { closePlayer(created); return; }

            VideoControl vc = null;
            try
            {
                vc = (VideoControl) created.getControl("VideoControl");
            }
            catch (Throwable ignored) { }

            VolumeControl vol = null;
            try
            {
                vol = (VolumeControl) created.getControl("VolumeControl");
                if (vol != null) { vol.setLevel(volume); }
            }
            catch (Throwable ignored) { }

            updateMetrics();
            if (vc != null)
            {
                vc.initDisplayMode(VideoControl.USE_DIRECT_VIDEO, this);
                fitVideo(vc);
                vc.setVisible(true);
            }

            synchronized (this)
            {
                if (closed) { closePlayer(created); return; }
                player = created;
                videoControl = vc;
                volumeControl = vol;
            }
            created.start();
            playing = true;
            status = "";
            repaint();
        }
        catch (Throwable ex)
        {
            failed = true;
            closePlayer(created);
            if (!closed)
            {
                String msg = ex.getMessage();
                status = "Cannot play in app"
                        + (msg != null && msg.length() > 0 ? ": " + msg : "")
                        + " (use External)";
                repaint();
            }
        }
    }

    private void fitVideo(VideoControl vc)
    {
        if (vc == null) { return; }
        try
        {
            updateMetrics();
            int areaW = metrics.width;
            int areaH = metrics.bodyHeight;
            int sw = vc.getSourceWidth();
            int sh = vc.getSourceHeight();
            int dw = areaW;
            int dh = areaH;
            if (sw > 0 && sh > 0)
            {
                if (sw * areaH > sh * areaW)
                {
                    dh = Math.max(1, areaW * sh / sw);
                }
                else
                {
                    dw = Math.max(1, areaH * sw / sh);
                }
            }
            vc.setDisplayLocation((areaW - dw) / 2,
                    metrics.bodyTop + (areaH - dh) / 2);
            vc.setDisplaySize(dw, dh);
        }
        catch (Throwable ignored) { }
    }

    public void close()
    {
        closed = true;
        playing = false;
        Player p;
        synchronized (this)
        {
            p = player;
            player = null;
            videoControl = null;
            volumeControl = null;
        }
        closePlayer(p);
    }

    private void closePlayer(Player p)
    {
        if (p == null) { return; }
        try { p.removePlayerListener(this); } catch (Throwable ignored) { }
        try { p.stop(); } catch (Throwable ignored) { }
        try { p.deallocate(); } catch (Throwable ignored) { }
        try { p.close(); } catch (Throwable ignored) { }
    }

    public void commandAction(Command c, Displayable d)
    {
        if (c == cmdExternal)
        {
            close();
            if (listener != null) { listener.onVideoExternal(url); }
            return;
        }
        close();
        if (listener != null) { listener.onVideoClose(); }
    }

    public void playerUpdate(Player p, String event, Object data)
    {
        if (PlayerListener.END_OF_MEDIA.equals(event))
        {
            playing = false;
            status = "Finished (press OK to replay)";
            repaint();
        }
        else if (PlayerListener.ERROR.equals(event))
        {
            playing = false;
            status = "Playback error (use External)";
            repaint();
        }
    }

    protected void sizeChanged(int w, int h)
    {
        updateMetrics();
        fitVideo(videoControl);
        repaint();
    }

    protected void keyPressed(int keyCode)
    {
        int action = 0;
        try { action = getGameAction(keyCode); } catch (Throwable ignored) { }
        if (handleSoftKeys(keyCode, action)) { return; }

        if (action == FIRE || keyCode == Canvas.KEY_NUM5)
        {
            togglePlay();
            return;
        }
        if (action == UP || keyCode == Canvas.KEY_NUM2)
        {
            adjustVolume(10);
        }
        else if (action == DOWN || keyCode == Canvas.KEY_NUM8)
        {
            adjustVolume(-10);
        }
    }

    private void togglePlay()
    {
        Player p = player;
        if (p == null) { return; }
        try
        {
            if (playing)
            {
                p.stop();
                playing = false;
                status = "Paused";
            }
            else
            {
                if (p.getState() == Player.PREFETCHED || p.getState() == Player.REALIZED)
                {
                    p.start();
                    playing = true;
                    status = "";
                }
            }
            repaint();
        }
        catch (Throwable ignored) { }
    }

    private void adjustVolume(int delta)
    {
        volume = Math.max(0, Math.min(100, volume + delta));
        VolumeControl vol = volumeControl;
        if (vol != null)
        {
            try { vol.setLevel(volume); } catch (Throwable ignored) { }
        }
        status = "Volume " + volume + "%";
        repaint();
    }

    protected void paint(Graphics g)
    {
        updateMetrics();
        g.setColor(0x000000);
        g.fillRect(0, 0, metrics.width, metrics.height);
        UiChrome.header(g, theme, metrics, font, title,
                playing ? "Streaming" : "Video");

        if (status.length() > 0)
        {
            g.setFont(font);
            g.setColor(0xFFFFFF);
            g.drawString(UiChrome.clip(status, font, metrics.width - 16),
                    metrics.width / 2, metrics.bodyTop + metrics.bodyHeight / 2,
                    Graphics.TOP | Graphics.HCENTER);
        }
        paintSoftKeys(g, theme, metrics, font, font);
    }

    private void updateMetrics()
    {
        softKeyMetrics(metrics, font, font);
        metrics.update(getWidth(), getHeight(), font, font);
    }
}
