package sk.housenail.manager

/** A displayed snapshot is not a write credential. Uses monotonic elapsed time. */
internal object R96ReadFreshness {
    fun current(online:Boolean,checkedEpoch:Long,epoch:Long,checkedAt:Long,now:Long,maxAge:Long,hasError:Boolean):Boolean =
        online && !hasError && checkedEpoch==epoch && checkedAt>=0 && now>=checkedAt && maxAge>0 && now-checkedAt<=maxAge
    fun retainTransportFailure(sameScope:Boolean,transportFailure:Boolean):Boolean = sameScope && transportFailure
}
