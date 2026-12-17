package sk.housenail.manager

/** A displayed snapshot is not a write credential. Uses monotonic elapsed time. */
internal object R96ReadFreshness {
    fun current(online:Boolean,checkedEpoch:Long,epoch:Long,checkedAt:Long,now:Long,maxAge:Long,hasError:Boolean):Boolean =
        online && !hasError && checkedEpoch==epoch && checkedAt>=0 && now>=checkedAt && maxAge>0 && now-checkedAt<=maxAge
    fun retainTransportFailure(sameScope:Boolean,transportFailure:Boolean):Boolean = sameScope && transportFailure

    // Recovery can preserve a previously verified catalog as a read-only
    // preview, but a new generation must confirm it before any slot selection.
    fun currentAttempt(request:Int,generation:Int,requestEpoch:Long,epoch:Long):Boolean =
        request==generation && requestEpoch==epoch

    fun needsFullCatalogConfirmation(serviceCount:Int,fullRead:Boolean):Boolean =
        serviceCount==0 && !fullRead

    fun usageRefreshDue(lastAttempt:Long,now:Long,changed:Boolean,failed:Boolean):Boolean {
        if(lastAttempt<0 || now<lastAttempt)return true
        val interval=if(failed)30_000L else if(changed)5_000L else 120_000L
        return now-lastAttempt>=interval
    }
}
