package metrics4s.runtime.zio

trait ZioInstances extends bridge4s.ZioInstances, TaskToDispatchInstance

object ZioInstances extends ZioInstances
