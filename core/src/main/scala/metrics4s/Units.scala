package metrics4s

opaque type Ratio = Double

object Ratio:
  def from(value: Double): Option[Ratio]            = Option.when(value >= 0 && value <= 1)(value)
  def apply(value: Double): Ratio                   = from(value).getOrElse(throw IllegalArgumentException("A ratio must be finite and between 0 and 1"))
  extension (ratio: Ratio) inline def value: Double = ratio

opaque type ByteCount = Long

object ByteCount:
  def from(value: Long): Option[ByteCount]            = Option.when(value >= 0)(value)
  def apply(value: Long): ByteCount                   = from(value).getOrElse(throw IllegalArgumentException("A byte count must be nonnegative"))
  extension (count: ByteCount) inline def value: Long = count
