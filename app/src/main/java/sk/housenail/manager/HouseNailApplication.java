package sk.housenail.manager;

public final class HouseNailApplication extends android.app.Application {
    @Override public void onCreate() {
        super.onCreate();
        HNNativeSession.initialize(this);
        HNVerifiedCache.initialize(this);
        R93LocalStore.initialize(this);
        R93VisitJournal.initialize(this);
        HNBookingJournalR10824.initialize(this);
    }
}
