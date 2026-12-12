package tg.api;

import java.io.IOException;
import java.io.InputStream;

import tg.mem.MemoryBudget;
import tg.mt.MtClient;
import tg.tl.TlObj;
import tg.tl.TlParser;
import tg.tl.TlReader;

/**
 * upload.getFile exposed as a bounded stream. At most one 32 KiB TL bytes
 * field is retained, and closing the stream closes its dedicated MT session.
 */
public final class PhotoInputStream extends InputStream
{
    /** Small seam used by scripted tests; production wraps a dedicated MtClient. */
    public interface Source
    {
        byte[] invoke(byte[] query) throws IOException;
        void close();
    }

    public static final int CHUNK = 32 * 1024;

    /** Ceiling for a document whose advertised size is missing or wrong. */
    public static final long MAX_DOCUMENT_BYTES = 32L * 1024 * 1024;

    private Source source;
    private final PhotoRef photo;
    private final PhotoSizeRef size;
    private final DocumentRef document;
    private final Peer avatarPeer;
    private final AvatarRef avatar;
    private final DownloadToken token;
    private final long startOffset;
    private byte[] chunk;
    private int chunkAt;
    private long offset;
    /** Bytes at the start of the first chunk that precede the requested offset. */
    private int leadingSkip;
    private boolean eof;

    PhotoInputStream(MtClient client, PhotoRef photo, PhotoSizeRef size,
                     DownloadToken token)
    {
        this(client == null ? null : new MtSource(client), photo, size, token);
    }

    public PhotoInputStream(Source source, PhotoRef photo, PhotoSizeRef size,
                            DownloadToken token)
    {
        this.source = source;
        this.photo = photo;
        this.size = size;
        this.document = null;
        this.avatarPeer = null;
        this.avatar = null;
        this.token = token == null ? new DownloadToken() : token;
        this.startOffset = 0;
        if (size.kind == PhotoSizeRef.CACHED)
        {
            chunk = size.bytes == null ? new byte[0] : size.bytes;
            offset = chunk.length;
            eof = true;
            this.token.progress(chunk.length, chunk.length);
        }
    }

    PhotoInputStream(MtClient client, Peer peer, AvatarRef avatar,
                     DownloadToken token)
    {
        this(client == null ? null : new MtSource(client), peer, avatar, token);
    }

    /** Avatar variant over an arbitrary source; see the photo constructor. */
    public PhotoInputStream(Source source, Peer peer, AvatarRef avatar,
                            DownloadToken token)
    {
        this.source = source;
        this.photo = null;
        this.size = null;
        this.document = null;
        this.avatarPeer = peer;
        this.avatar = avatar;
        this.token = token == null ? new DownloadToken() : token;
        this.startOffset = 0;
    }

    /** A document stream: same chunking, no photo decoding assumptions. */
    public PhotoInputStream(Source source, DocumentRef document,
                            DownloadToken token)
    {
        this(source, document, 0, token);
    }

    /**
     * A document stream starting at an offset. The local HTTP streamer uses
     * this to answer a Range request without caching the whole file.
     */
    public PhotoInputStream(Source source, DocumentRef document,
                            long startOffset, DownloadToken token)
    {
        this.source = source;
        this.photo = null;
        this.size = null;
        this.document = document;
        this.avatarPeer = null;
        this.avatar = null;
        this.token = token == null ? new DownloadToken() : token;
        this.startOffset = startOffset < 0 ? 0 : startOffset;
        // upload.getFile only accepts an offset on a chunk boundary (a multiple
        // of 4 KiB that does not make the chunk cross a 1 MiB edge). A media
        // player seeks to any byte, so ask for the boundary at or below it and
        // drop the extra leading bytes locally.
        long aligned = this.startOffset - (this.startOffset % CHUNK);
        offset = aligned;
        leadingSkip = (int) (this.startOffset - aligned);
    }

    public int bytesRead()
    {
        // Before the first chunk arrives the aligned offset is below the
        // requested one, which would read as a negative count.
        long read = offset - startOffset - availableInChunk();
        return read < 0 ? 0 : (int) read;
    }

    public int expectedBytes()
    {
        if (document != null)
        {
            long left = Math.max(0, document.size - startOffset);
            return (int) Math.min(left, 0x7fffffffL);
        }
        return size == null ? 0 : size.size;
    }

    public int read() throws IOException
    {
        byte[] one = new byte[1];
        int n = read(one, 0, 1);
        return n < 0 ? -1 : one[0] & 0xff;
    }

    public int read(byte[] out, int off, int len) throws IOException
    {
        if (out == null) { throw new NullPointerException(); }
        if (off < 0 || len < 0 || off + len > out.length)
        {
            throw new IndexOutOfBoundsException();
        }
        if (len == 0) { return 0; }
        checkCancelled();
        // A loop, not an if: after dropping the leading bytes of the first
        // chunk there can be nothing left to hand out yet.
        while (chunk == null || chunkAt >= chunk.length)
        {
            if (eof) { return -1; }
            fetch();
            if (chunk.length == 0) { return -1; }
        }
        int count = Math.min(len, chunk.length - chunkAt);
        System.arraycopy(chunk, chunkAt, out, off, count);
        chunkAt += count;
        return count;
    }

    private void fetch() throws IOException
    {
        checkCancelled();
        if (source == null) { eof = true; chunk = new byte[0]; return; }
        long limit = document != null
                ? (document.size > 0 ? document.size : MAX_DOCUMENT_BYTES)
                : MemoryBudget.photoCompressedBytes();
        if (offset >= limit)
        {
            throw new IOException((document != null ? "document" : "photo")
                    + " exceeds the " + limit + " byte download limit");
        }
        byte[] query = document != null
                ? Requests.getDocumentFile(document, offset, CHUNK)
                : (avatar == null
                        ? Requests.getPhotoFile(photo, size, offset, CHUNK)
                        : Requests.getAvatarFile(avatarPeer, avatar, offset,
                                                 CHUNK));
        byte[] body = source.invoke(query);
        int constructor = new TlReader(body).readInt();
        if (constructor == Api.UPLOAD_FILE_CDN_REDIRECT)
        {
            throw new IOException("server requested unsupported CDN redirect");
        }
        TlObj result = TlParser.parse(new TlReader(body));
        if (result == null) { throw new IOException("empty upload.getFile result"); }
        if (result.id != Api.UPLOAD_FILE)
        {
            throw new IOException("unexpected upload.getFile result 0x"
                    + Integer.toHexString(result.id));
        }
        byte[] bytes = result.bytes(Api.F_UPLOAD_FILE__BYTES);
        if (bytes == null) { bytes = new byte[0]; }
        if (bytes.length > CHUNK)
        {
            throw new IOException("oversized upload.getFile chunk " + bytes.length);
        }
        if (offset + bytes.length > limit
                || (size != null && size.size > 0
                    && offset + bytes.length > size.size))
        {
            throw new IOException("file data exceeds advertised bound");
        }
        chunk = bytes;
        chunkAt = 0;
        if (leadingSkip > 0)
        {
            chunkAt = Math.min(leadingSkip, bytes.length);
            leadingSkip = 0;
        }
        offset += bytes.length;
        eof = bytes.length < CHUNK || (size != null && size.size > 0
                && offset >= size.size)
                || (document != null && document.size > 0
                    && offset >= document.size);
        token.progress((int) (offset - startOffset), expectedBytes());
    }

    private int availableInChunk()
    {
        return chunk == null ? 0 : chunk.length - chunkAt;
    }

    private void checkCancelled() throws IOException
    {
        if (token.isCancelled())
        {
            close();
            throw new IOException("photo download cancelled");
        }
    }

    public void close()
    {
        Source open = source;
        source = null;
        if (open != null) { open.close(); }
        chunk = null;
        eof = true;
    }

    private static final class MtSource implements Source
    {
        private MtClient client;

        MtSource(MtClient client) { this.client = client; }

        public byte[] invoke(byte[] query) throws IOException
        {
            if (client == null) { throw new IOException("media session closed"); }
            return client.invokeWithSaltRetry(query);
        }

        public void close()
        {
            MtClient open = client;
            client = null;
            if (open != null) { open.close(); }
        }
    }
}
