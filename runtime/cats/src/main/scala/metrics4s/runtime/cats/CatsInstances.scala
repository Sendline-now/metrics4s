package metrics4s.runtime.cats

trait CatsInstances extends bridge4s.CatsInstances, AsyncToDispatchInstance

object CatsInstances extends CatsInstances
