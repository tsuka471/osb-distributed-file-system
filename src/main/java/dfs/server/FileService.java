package dfs.server;

import dfs.protocol.ProtocolException;
import dfs.protocol.ResultCode;

import java.io.IOException;

/**
 * ファイル処理の境界。RequestHandler はこのクラスを通してファイルを扱う。
 *
 * <p>Phase 1 は接続を1件ずつ順番に処理するため排他はない。
 * Phase 2（#15, #16）で、ファイル単位の排他と保存版（VersionManager）による比較をここに追加する。</p>
 */
public class FileService {

    private final FileManager files;

    public FileService(FileManager files) {
        this.files = files;
    }

    public FileManager files() {
        return files;
    }

    /** OPEN: ファイル全体を返す。存在しなければ FILE_NOT_FOUND（新規作成はしない）。 */
    public byte[] open(String path) throws IOException {
        String key = files.toKey(path);
        return files.read(key);
    }

    /**
     * CLOSE: ファイル全体を置き換える。内容は呼び出し前に完全に受信しておくこと。
     * open 後にサーバ上で削除されていた場合は FILE_NOT_FOUND（勝手に作り直さない）。
     */
    public void close(String path, byte[] data) throws IOException {
        String key = files.toKey(path);
        if (!files.exists(key)) {
            throw new ProtocolException(ResultCode.FILE_NOT_FOUND, "file not found: " + key);
        }
        files.write(key, data);
    }
}
