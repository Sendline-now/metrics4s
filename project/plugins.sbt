addSbtPlugin("com.github.sbt"      % "sbt-pgp"          % "2.4.0")
addSbtPlugin("com.typesafe"        % "sbt-mima-plugin"  % "1.2.1")
addSbtPlugin("org.jetbrains.scala" % "sbt-ide-settings" % "1.1.4")
addSbtPlugin("org.scalameta"       % "sbt-scalafmt"     % "2.6.2")
addSbtPlugin("com.timushev.sbt"    % "sbt-updates"      % "0.7.1")
addSbtPlugin("pl.project13.scala"  % "sbt-jmh"          % "0.4.8")
addSbtPlugin("com.eed3si9n"        % "sbt-salad-days"   % "0.2.0")

dependencyOverrides ++= Seq(
  "org.bouncycastle"     % "bcpg-jdk18on"   % "1.87",
  "org.bouncycastle"     % "bcprov-jdk18on" % "1.87",
  "org.bouncycastle"     % "bcutil-jdk18on" % "1.87",
  "com.squareup.okhttp3" % "okhttp"         % "4.12.0",
  "com.squareup.okio"    % "okio"           % "3.18.2",
)
