package dfs.client;

import java.util.Arrays;

/**
 * open で取得したファイル全体を保持するメモリ上のキャッシュ（decisions/ADR-001）。
 *
 * <p>Java の配列は長さを変えられないため、確保した配列 {@code buffer} とファイルの長さ {@code size}
 * を分けて持つ。write で末尾を超えたら、より大きな配列に作り直す。</p>
 *
 * <p>位置の管理とモードの確認は呼び出し側（DfsClient / RemoteFileHandle）が行う。</p>
 */
public class FileCache {

    private byte[] buffer;
    private int size;
    private boolean dirty;

    public FileCache(byte[] contents) {
        this.buffer = contents.clone();
        this.size = contents.length;
    }

    /** ファイルの長さ（バイト）。 */
    public int size() {
        return size;
    }

    /** write で変更されたか。 */
    public boolean isDirty() {
        return dirty;
    }

    /**
     * ファイル上の {@code position} から最大 {@code length} バイトを {@code dst[offset..]} へコピーする。
     *
     * @return コピーしたバイト数。{@code position} がファイル末尾以降なら -1（EOF）。
     *         ただし {@code length} が 0 なら常に 0
     */
    public int read(long position, byte[] dst, int offset, int length) {
        if (length == 0) {
            return 0;
        }
        if (position >= size) {
            return -1;
        }
        int n = (int) Math.min(length, size - position);
        System.arraycopy(buffer, (int) position, dst, offset, n);
        return n;
    }

    /**
     * ファイル上の {@code position} から {@code src[offset..offset+length)} で上書きする。
     * 末尾を超える分はファイルを伸ばす。{@code position} が末尾より先なら、間は 0 で埋める。
     * 1バイト以上書いたら dirty にする。
     *
     * @param maxSize ファイルの上限。超える場合は IllegalArgumentException
     * @return 書いたバイト数（= length）
     */
    public int write(long position, byte[] src, int offset, int length, long maxSize) {
        if (length == 0) {
            return 0;
        }
        long end = position + length;
        if (end > maxSize) {
            throw new IllegalArgumentException("file would exceed the max size " + maxSize + " bytes");
        }
        if (end > buffer.length) {
            long grown = Math.max(end, Math.min(maxSize, (long) buffer.length * 2));
            buffer = Arrays.copyOf(buffer, (int) grown);
        }
        if (position > size) {
            Arrays.fill(buffer, size, (int) position, (byte) 0);
        }
        System.arraycopy(src, offset, buffer, (int) position, length);
        size = (int) Math.max(size, end);
        dirty = true;
        return length;
    }

    /** ファイル内容全体のコピー（close で送る内容）。 */
    public byte[] contents() {
        return Arrays.copyOf(buffer, size);
    }

    /** close 成功後にメモリを解放する。 */
    public void release() {
        buffer = new byte[0];
        size = 0;
        dirty = false;
    }
}
