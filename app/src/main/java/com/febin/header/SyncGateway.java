package com.febin.header;

/**
 * 同步接口预留。第一版本机存储，只把变更写入 sync_queue；
 * 接 ERP 或云端共享后端时，替换此实现即可，业务层不用改。
 */
public interface SyncGateway {
    void onLocalChange(String entity, String entityId, String op, String payload);
    String displayName();
}

/** 第一版实现：变更入本地队列，不发起任何网络请求。 */
final class LocalOnlySyncGateway implements SyncGateway {
    @Override
    public void onLocalChange(String entity, String entityId, String op, String payload) {
        // 队列写入由 Db.enqueue 完成，这里刻意不做网络调用。
    }

    @Override
    public String displayName() {
        return "本机存储";
    }
}
