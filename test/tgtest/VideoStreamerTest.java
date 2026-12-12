package tgtest;

import tg.plat.VideoStreamer;

/** Loopback video URL and HTTP range parsing, without opening a socket. */
public final class VideoStreamerTest implements Test
{
    public String name() { return "video-streamer"; }

    public void run() throws Exception
    {
        Assert.equal("loopback URL",
                "http://127.0.0.1:4712/resygram.mp4",
                VideoStreamer.urlForPort(4712, "video/mp4"));
        Assert.equal("3gp path", "/resygram.3gp",
                VideoStreamer.pathFor("video/3gpp"));
        Assert.equal("no range", 0L, VideoStreamer.rangeStart(null));
        Assert.equal("range from zero", 0L,
                VideoStreamer.rangeStart("bytes=0-4095"));
        Assert.equal("range from a seek", 32768L,
                VideoStreamer.rangeStart("bytes=32768-"));
        Assert.equal("bad range is ignored", 0L,
                VideoStreamer.rangeStart("bytes=abc-4095"));

        String request = "GET /resygram.mp4 HTTP/1.1\r\n"
                + "Host: 127.0.0.1:4712\r\n"
                + "Range: bytes=65536-\r\n"
                + "\r\n";
        Assert.equal("header lookup", "bytes=65536-",
                VideoStreamer.header(request, "Range:"));
        Assert.equal("missing header", null,
                VideoStreamer.header(request, "Referer:"));
        Assert.equal("header range", 65536L,
                VideoStreamer.rangeStart(VideoStreamer.header(request,
                        "Range:")));
        ranges();
    }

    private static void expectRange(String name, String header, long total,
                                    long start, long end, long partial)
    {
        long[] got = VideoStreamer.resolveRange(header, total);
        Assert.isTrue(name + " is satisfiable", got != null);
        Assert.equal(name + " start", start, got[0]);
        Assert.equal(name + " end", end, got[1]);
        Assert.equal(name + " partial", partial, got[2]);
    }

    private static void ranges()
    {
        expectRange("no header is the whole file", null, 1000, 0, 999, 0);
        expectRange("open ended from zero", "bytes=0-", 1000, 0, 999, 1);
        expectRange("bounded", "bytes=100-199", 1000, 100, 199, 1);
        expectRange("end past the file is clamped", "bytes=900-5000", 1000,
                900, 999, 1);
        // The tail of an MP4 holds its moov atom when it is not faststart.
        expectRange("suffix", "bytes=-100", 1000, 900, 999, 1);
        expectRange("suffix larger than the file", "bytes=-5000", 1000,
                0, 999, 1);
        expectRange("first of several", "bytes=0-99,200-299", 1000, 0, 99, 1);
        expectRange("end before start is ignored", "bytes=5-2", 1000,
                0, 999, 0);
        expectRange("garbage is ignored", "gimme", 1000, 0, 999, 0);
        Assert.isTrue("start past the end is not satisfiable",
                VideoStreamer.resolveRange("bytes=1000-", 1000) == null);
        Assert.isTrue("empty suffix is not satisfiable",
                VideoStreamer.resolveRange("bytes=-0", 1000) == null);
    }
}
