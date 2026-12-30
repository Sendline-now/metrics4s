package metrics4s.runtime.ox

import ox.useInScope

import metrics4s.Allocated

object syntax:
  trait AllocatedSyntax:
    extension [A](allocated: Allocated[Direct, A])
      def toScope: Direct[A] =
        val (value, _) = useInScope[(A, Direct[Unit])](allocated.allocate)((_, release) => release)
        value

  given AllocatedSyntax = new AllocatedSyntax {}
