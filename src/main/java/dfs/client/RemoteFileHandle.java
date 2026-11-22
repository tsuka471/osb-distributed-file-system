package dfs.client;

import dfs.protocol.AccessMode;

import java.net.InetSocketAddress;

/**
 * open したファイルのハンドル（引換券）。
 * 接続先、パス、アクセスモード、ローカルキャッシュ、現在位置、開閉状態を持つ。
 *
 * <p>状態を変えるのは {@link DfsClient} だけ。利用者は読み取り用のメソッドだけ使える。
 * ハンドルごとに独立しているので、同じファイルを2回 open すると別々のキャッシュと位置を持つ。</p>
 *
 * <p>Phase 2（#16）では、取得時の保存版をここに追加する。</p>
 */
public final class RemoteFileHandle {

    private final String siteName;
    private final InetSocketAddress address;
    private final String path;
    private final AccessMode mode;
    final FileCache cache;

    /** ファイル上の現在位置（バイト）。read と write で共有する。 */
    long position;
    boolean open = true;

    RemoteFileHandle(String siteName, InetSocketAddress address, String path, AccessMode mode, FileCache cache) {
        this.siteName = siteName;
        this.address = address;
        this.path = path;
        this.mode = mode;
        this.cache = cache;
    }

    public String siteName() {
        return siteName;
    }

    InetSocketAddress address() {
        return address;
    }

    public String path() {
        return path;
    }

    public AccessMode mode() {
        return mode;
    }

    public synchronized long position() {
        return position;
    }

    public synchronized boolean isOpen() {
        return open;
    }

    /** write で変更されていて、まだ書き戻していないか。 */
    public synchronized boolean isDirty() {
        return cache.isDirty();
    }

    /** キャッシュ上のファイルの長さ。 */
    public synchronized long size() {
        return cache.size();
    }

    /**
     * キャッシュの内容のコピー。close が通信失敗で終わったときに、編集内容を取り出すために使える。
     */
    public synchronized byte[] cachedContents() {
        return cache.contents();
    }

    @Override
    public String toString() {
        return "RemoteFileHandle[" + siteName + " " + path + " " + mode + (open ? "" : " closed") + "]";
    }
}
