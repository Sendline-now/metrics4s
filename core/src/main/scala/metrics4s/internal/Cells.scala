package metrics4s.internal

import java.util.concurrent.ConcurrentHashMap

import metrics4s.*

private[metrics4s] sealed trait Cells[C, L]:
  def series: Series[C]
  def labels: Labels[L]
  def apply(labels: L): C
  def precreated: Option[Int]

private[metrics4s] object Cells:
  final class Precreated[C, L](val series: Series[C], val labels: Labels[L], cells: Array[Any]) extends Cells[C, L]:
    def apply(values: L): C     = cells(labels.index(values)).asInstanceOf[C]
    def at(index: Int): C       = cells(index).asInstanceOf[C]
    def precreated: Option[Int] = Some(cells.length)

  type Key = String | Seq[String]

  final class Lookup[C, L](
      val series: Series[C],
      val labels: Labels[L],
      metric: MetricName,
      capacity: Int,
      overflow: Overflow,
      fallback: Option[IArray[String]],
      ignored: C,
      dropped: () => Unit,
  ) extends Cells[C, L]:
    private val known = ConcurrentHashMap[Key, C]()
    private val other = fallback.map(values => create(if values.length == 1 then values(0) else values.toSeq))

    def precreated: Option[Int] = None
    def apply(values: L): C     = resolve(labels.key(values))

    private def exceeded: IllegalStateException = IllegalStateException(s"${metric.value} exceeded its active series budget")

    private def rendered(key: Key): IArray[String] =
      key match
        case value: String  => IArray(value)
        case values: Seq[?] => IArray.from(values.asInstanceOf[Seq[String]])

    private def create(key: Key): C =
      val cell = series.cell(rendered(key))
      known.put(key, cell): Unit
      cell

    def resolve(key: Key): C =
      val cell = known.get(key)
      if cell != null then cell
      else
        synchronized {
          val existing = known.get(key)
          if existing != null then existing
          else if known.size < capacity then create(key)
          else
            other.getOrElse {
              overflow match
                case Overflow.Reject => throw exceeded
                case Overflow.Drop   =>
                  dropped()
                  ignored
            }
        }

    def retain(keys: Set[Key]): Unit =
      if keys.size > capacity && overflow == Overflow.Reject then throw exceeded
      val iterator = known.keySet.iterator()
      while iterator.hasNext do
        val key = iterator.next()
        if !keys.contains(key) then
          series.remove(rendered(key))
          iterator.remove()

  def precreate[C, L](series: Series[C], labels: Labels[L], size: Int): Precreated[C, L] =
    Precreated(series, labels, Array.tabulate[Any](size)(index => series.cell(labels.renderAt(index))))
