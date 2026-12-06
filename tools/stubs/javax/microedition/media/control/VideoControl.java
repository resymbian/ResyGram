package javax.microedition.media.control;

import javax.microedition.media.Control;
import javax.microedition.media.MediaException;

/** Compile-time JSR-135 VideoControl stub (provided by the handset at runtime). */
public interface VideoControl extends Control
{
    int USE_DIRECT_VIDEO = 1;

    Object initDisplayMode(int mode, Object arg);
    void setDisplayLocation(int x, int y);
    void setDisplaySize(int width, int height) throws MediaException;
    void setDisplayFullScreen(boolean fullScreenMode) throws MediaException;
    void setVisible(boolean visible);
    int getSourceWidth();
    int getSourceHeight();
}
