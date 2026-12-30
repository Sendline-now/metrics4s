package metrics4s.runtime.rapid

trait RapidInstances extends bridge4s.RapidInstances, TaskToDispatchInstance

object RapidInstances extends RapidInstances
