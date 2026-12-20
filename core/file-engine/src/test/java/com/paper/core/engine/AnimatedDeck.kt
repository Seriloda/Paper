package com.paper.core.engine

import com.paper.core.engine.slides.Box
import com.paper.core.engine.slides.PptxDoc
import com.paper.core.engine.slides.root
import org.apache.poi.xslf.usermodel.SlideLayout
import org.apache.poi.xslf.usermodel.XSLFTextShape
import org.w3c.dom.Element

/**
 * A deck with PowerPoint animations and transitions written as PowerPoint writes them: used by the
 * parser tests and as a device fixture (动画.pptx).
 *
 * Slide 1 (fade transition): title, nothing animated.
 * Slide 2 (push up): click 1 title flies in from the bottom and the circle fades in with it;
 * click 2 the three bullets wipe in from the left one after another; click 3 the circle spins once;
 * click 4 the square moves right along a path while the circle fades out.
 * Slide 3 (vortex in mc:AlternateContent, fade fallback; advances by itself after 3 s): a box
 * zooms in by itself as the slide arrives.
 */
object AnimatedDeck {
    const val P = "http://schemas.openxmlformats.org/presentationml/2006/main"

    class Ids(val title: Int, val circle: Int, val bullets: Int, val square: Int, val box: Int)

    fun build(): Pair<PptxDoc, Ids> {
        val p = PptxDoc.blank()
        (p.slide(0).placeholders[0] as XSLFTextShape).text = "动画与切换测试"
        (p.slide(0).placeholders.getOrNull(1) as? XSLFTextShape)?.text = "轻点播放每一个动画"
        val s1 = p.addSlide(0, SlideLayout.BLANK)
        val title = p.addTextBox(s1, "飞入的标题", Box(914400L, 457200L, 10363200L, 914400L), 40f)
        val circle = p.addShape(s1, "ellipse", Box(9144000L, 1828800L, 1828800L, 1828800L), 0xFFFF9500.toInt())
        val bullets = p.addTextBox(s1, "第一条：逐条擦除\n第二条：自左向右\n第三条：依次出现", Box(914400L, 1828800L, 7315200L, 2743200L), 28f)
        val square = p.addShape(s1, "rect", Box(914400L, 5029200L, 1219200L, 1219200L), 0xFF0071E3.toInt())
        val s2 = p.addSlide(s1, SlideLayout.BLANK)
        val box = p.addShape(s2, "roundRect", Box(3657600L, 1828800L, 4876800L, 3200400L), 0xFF34C759.toInt())
        p.addTextBox(s2, "自动放大出现，3 秒后自动翻页", Box(914400L, 457200L, 10363200L, 914400L), 32f)

        inject(p, 0, """<p:transition xmlns:p="$P" spd="med"><p:fade/></p:transition>""")
        inject(p, s1, """<p:transition xmlns:p="$P" spd="slow"><p:push dir="u"/></p:transition>""")
        inject(p, s1, timing(title, circle, bullets, square))
        inject(
            p, s2,
            """<mc:AlternateContent xmlns:mc="http://schemas.openxmlformats.org/markup-compatibility/2006" xmlns:p="$P" xmlns:p14="http://schemas.microsoft.com/office/powerpoint/2010/main">
              <mc:Choice Requires="p14"><p:transition spd="slow" p14:dur="1200" advTm="3000"><p14:vortex dir="r"/></p:transition></mc:Choice>
              <mc:Fallback><p:transition spd="slow" advTm="3000"><p:fade/></p:transition></mc:Fallback></mc:AlternateContent>""",
        )
        inject(p, s2, autoTiming(box))
        return p to Ids(title, circle, bullets, square, box)
    }

    private fun inject(p: PptxDoc, i: Int, xml: String) {
        // A slide made in this session is a DocumentFragment holding p:sld's children.
        val root = p.slide(i).root()
        val frag = javax.xml.parsers.DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder()
            .parse(org.xml.sax.InputSource(java.io.StringReader(xml))).documentElement
        val node = root.ownerDocument.importNode(frag, true)
        var ext: org.w3c.dom.Node? = root.firstChild
        while (ext != null && ext.localName != "extLst") ext = ext.nextSibling
        root.insertBefore(node, ext)
    }

    private var tn = 3
    private fun id() = tn++

    private fun visible(spid: Int, para: Int? = null, show: Boolean = true, delay: Int = 0) =
        """<p:set><p:cBhvr><p:cTn id="${id()}" dur="1" fill="hold"><p:stCondLst><p:cond delay="$delay"/></p:stCondLst></p:cTn>${tgt(spid, para)}<p:attrNameLst><p:attrName>style.visibility</p:attrName></p:attrNameLst></p:cBhvr><p:to><p:strVal val="${if (show) "visible" else "hidden"}"/></p:to></p:set>"""

    private fun tgt(spid: Int, para: Int?) =
        if (para == null) """<p:tgtEl><p:spTgt spid="$spid"/></p:tgtEl>"""
        else """<p:tgtEl><p:spTgt spid="$spid"><p:txEl><p:pRg st="$para" end="$para"/></p:txEl></p:spTgt></p:tgtEl>"""

    private fun anim(spid: Int, attr: String, from: String, to: String, dur: Int) =
        """<p:anim calcmode="lin" valueType="num"><p:cBhvr additive="base"><p:cTn id="${id()}" dur="$dur" fill="hold"/>${tgt(spid, null)}<p:attrNameLst><p:attrName>$attr</p:attrName></p:attrNameLst></p:cBhvr><p:tavLst><p:tav tm="0"><p:val><p:strVal val="$from"/></p:val></p:tav><p:tav tm="100000"><p:val><p:strVal val="$to"/></p:val></p:tav></p:tavLst></p:anim>"""

    private fun effect(spid: Int, para: Int?, filter: String, inOut: String, dur: Int) =
        """<p:animEffect transition="$inOut" filter="$filter"><p:cBhvr><p:cTn id="${id()}" dur="$dur"/>${tgt(spid, para)}</p:cBhvr></p:animEffect>"""

    private fun fx(preset: Int, cls: String, node: String, body: String, delay: Int = 0, sub: Int = 0) =
        """<p:par><p:cTn id="${id()}" presetID="$preset" presetClass="$cls" presetSubtype="$sub" fill="hold" nodeType="$node"><p:stCondLst><p:cond delay="$delay"/></p:stCondLst><p:childTnLst>$body</p:childTnLst></p:cTn></p:par>"""

    private fun sub(delay: Int, vararg effects: String) =
        """<p:par><p:cTn id="${id()}" fill="hold"><p:stCondLst><p:cond delay="$delay"/></p:stCondLst><p:childTnLst>${effects.joinToString("")}</p:childTnLst></p:cTn></p:par>"""

    private fun click(vararg subs: String) =
        """<p:par><p:cTn id="${id()}" fill="hold"><p:stCondLst><p:cond delay="indefinite"/></p:stCondLst><p:childTnLst>${subs.joinToString("")}</p:childTnLst></p:cTn></p:par>"""

    private fun auto(vararg subs: String) =
        """<p:par><p:cTn id="${id()}" fill="hold"><p:stCondLst><p:cond delay="indefinite"/><p:cond evt="onBegin" delay="0"><p:tn val="2"/></p:cond></p:stCondLst><p:childTnLst>${subs.joinToString("")}</p:childTnLst></p:cTn></p:par>"""

    private fun wrap(groups: String) =
        """<p:timing xmlns:p="$P"><p:tnLst><p:par><p:cTn id="1" dur="indefinite" restart="never" nodeType="tmRoot"><p:childTnLst><p:seq concurrent="1" nextAc="seek"><p:cTn id="2" dur="indefinite" nodeType="mainSeq"><p:childTnLst>$groups</p:childTnLst></p:cTn><p:prevCondLst><p:cond evt="onPrev" delay="0"><p:tgtEl><p:sldTgt/></p:tgtEl></p:cond></p:prevCondLst><p:nextCondLst><p:cond evt="onNext" delay="0"><p:tgtEl><p:sldTgt/></p:tgtEl></p:cond></p:nextCondLst></p:seq></p:childTnLst></p:cTn></p:par></p:tnLst></p:timing>"""

    private fun timing(title: Int, circle: Int, bullets: Int, square: Int): String {
        tn = 3
        val flyIn = fx(2, "entr", "clickEffect", visible(title) + anim(title, "ppt_x", "#ppt_x", "#ppt_x", 500) + anim(title, "ppt_y", "1+#ppt_h/2", "#ppt_y", 500), sub = 4)
        val fadeIn = fx(10, "entr", "withEffect", visible(circle) + effect(circle, null, "fade", "in", 500))
        val wipe = (0..2).map { para -> fx(22, "entr", if (para == 0) "clickEffect" else "afterEffect", visible(bullets, para) + effect(bullets, para, "wipe(left)", "in", 500), sub = 8) }
        val spin = fx(8, "emph", "clickEffect", """<p:animRot by="21600000"><p:cBhvr><p:cTn id="${id()}" dur="2000" fill="hold"/>${tgt(circle, null)}<p:attrNameLst><p:attrName>r</p:attrName></p:attrNameLst></p:cBhvr></p:animRot>""")
        val path = fx(0, "path", "clickEffect", """<p:animMotion origin="layout" path="M 0 0 L 0.4 0 E" pathEditMode="relative" ptsTypes=""><p:cBhvr><p:cTn id="${id()}" dur="1000" fill="hold"/>${tgt(square, null)}<p:attrNameLst><p:attrName>ppt_x</p:attrName><p:attrName>ppt_y</p:attrName></p:attrNameLst></p:cBhvr></p:animMotion>""")
        val fadeOut = fx(10, "exit", "withEffect", effect(circle, null, "fade", "out", 500) + visible(circle, show = false, delay = 499))
        return wrap(
            click(sub(0, flyIn, fadeIn)) +
                click(sub(0, wipe[0]), sub(500, wipe[1]), sub(1000, wipe[2])) +
                click(sub(0, spin)) +
                click(sub(0, path, fadeOut)),
        )
    }

    private fun autoTiming(box: Int): String {
        tn = 3
        val zoom = fx(53, "entr", "afterEffect", visible(box) + """<p:animScale><p:cBhvr><p:cTn id="${id()}" dur="700" fill="hold"/>${tgt(box, null)}</p:cBhvr><p:from x="10000" y="10000"/><p:to x="100000" y="100000"/></p:animScale>""" + effect(box, null, "fade", "in", 700))
        return wrap(auto(sub(0, zoom)))
    }
}
