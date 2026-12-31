package com.netakiryosuke.ec.domain.repository;

import com.netakiryosuke.ec.domain.event.OrderEvent;

public interface OrderEventRepository {
    // 同じ注文確定TX内の正本id・版・操作結果を使用する。既存の内容は更新せず、完全同一再送だけ同じイベントを返す。
    OrderEvent save(OrderEvent event);
}
