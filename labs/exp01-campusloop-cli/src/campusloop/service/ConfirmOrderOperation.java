package campusloop.service;

import campusloop.domain.AuditAction;
import campusloop.domain.Listing;
import campusloop.domain.ListingStatus;
import campusloop.repository.DataStore;
import java.time.Clock;

/** 买家确认同时更新订单、商品和审计事件，仍在同一工作副本中提交。 */
final class ConfirmOrderOperation extends OrderOperation {
    ConfirmOrderOperation(DataStore store, Clock clock) { super(store, clock); }
    @Override protected void authorize(Context c) {
        requireSameUser(c.order().buyerId(), c.actor().id(), "只有本订单的买家可以确认完成");
    }
    @Override protected void mutate(Context c) {
        Listing listing = requireListing(c.work(), c.order().listingId());
        c.order().confirm(c.time());
        listing.markSold();
        c.work().saveListing(listing);
    }
    @Override protected AuditAction action() { return AuditAction.CONFIRM_RECEIPT; }
    @Override protected String description() {
        return "买家确认完成；关联商品转为「" + ListingStatus.SOLD.label() + "」并解除预订绑定";
    }
}
