package hardware

import circt.stage.ChiselStage
import hardware.cores.ecore.ECore

// 用法：mill hardware.runMain hardware.Elaborate [输出目录，默认 build]
object Elaborate extends App {
  val out = args.headOption.getOrElse("build")
  // 用 emitSystemVerilogFile 而非 emitSystemVerilog：后者只返回字符串，
  // 伴生的 layers-*.sv 不会落盘，Verilator 会报 Cannot find include file。
  val dir = java.nio.file.Paths.get(out).toAbsolutePath
  java.nio.file.Files.createDirectories(dir)
  val files = ChiselStage.emitSystemVerilogFile(
    new ECore,
    args = Array("-td", dir.toString),
    firtoolOpts = Array("-disable-all-randomization", "-strip-debug-info")
  )
  println(s"Emitted ${files.mkString(", ")}")
}