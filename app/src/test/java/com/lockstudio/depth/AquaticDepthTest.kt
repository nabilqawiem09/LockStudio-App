package com.lockstudio.depth

import android.content.SharedPreferences
import org.junit.Assert.*
import org.junit.Test

class AquaticDepthTest {
    private val w=64
    private val h=96

    internal class FakePrefs:SharedPreferences {
        val map=LinkedHashMap<String,Any?>()
        override fun getAll():MutableMap<String,*> =LinkedHashMap(map)
        override fun getString(key:String,default:String?)=map[key] as? String?:default
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key:String,default:MutableSet<String>?)=map[key] as? MutableSet<String>?:default
        override fun getInt(key:String,default:Int)=map[key] as? Int?:default
        override fun getLong(key:String,default:Long)=map[key] as? Long?:default
        override fun getFloat(key:String,default:Float)=map[key] as? Float?:default
        override fun getBoolean(key:String,default:Boolean)=map[key] as? Boolean?:default
        override fun contains(key:String)=key in map
        override fun registerOnSharedPreferenceChangeListener(l:SharedPreferences.OnSharedPreferenceChangeListener?){}
        override fun unregisterOnSharedPreferenceChangeListener(l:SharedPreferences.OnSharedPreferenceChangeListener?){}
        override fun edit():SharedPreferences.Editor=object:SharedPreferences.Editor {
            private val changes=LinkedHashMap<String,Any?>()
            private fun put(key:String,value:Any?)=apply{changes[key]=value}
            override fun putString(key:String,value:String?)=put(key,value)
            override fun putStringSet(key:String,value:MutableSet<String>?)=put(key,value)
            override fun putInt(key:String,value:Int)=put(key,value)
            override fun putLong(key:String,value:Long)=put(key,value)
            override fun putFloat(key:String,value:Float)=put(key,value)
            override fun putBoolean(key:String,value:Boolean)=put(key,value)
            override fun remove(key:String)=put(key,null)
            override fun clear()=apply{map.keys.forEach{changes[it]=null}}
            override fun commit():Boolean{for((k,v) in changes)if(v==null)map.remove(k) else map[k]=v;return true}
            override fun apply(){commit()}
        }
    }

    private fun rgb(r:Int,g:Int,b:Int)=(255 shl 24) or (r.coerceIn(0,255) shl 16) or (g.coerceIn(0,255) shl 8) or b.coerceIn(0,255)
    private fun image(color:(Int,Int)->Int)=IntArray(w*h){color(it%w,it/w)}
    private fun noise(x:Int,y:Int)=((x*73856093) xor (y*19349663)).ushr(7)%13-6

    // V16.0.8 wrote the Aquatic fit choice into every snapshot and then rejected that key on restore.
    @Test fun presetsRestoreInEveryDepthMode(){
        for(mode in MultiStyleDepthClockView.DepthMode.entries){
            val saved=FakePrefs().apply{edit().putString("depth_mode",mode.name).putInt("size",133).commit()}
            val target=FakePrefs().apply{edit().putInt("size",90).commit()}
            assertTrue(mode.name,ClockPresets.restore(target,ClockPresets.snapshot(saved)))
            assertEquals(mode.name,target.getString("depth_mode",null))
            assertEquals(133,target.getInt("size",0))
        }
    }

    @Test fun presetsAndProfilesKeepWaterSettings(){
        val saved=FakePrefs().apply{edit().putInt(AquaticPolicy.LINE,62).putInt(AquaticPolicy.BAND,7)
            .putInt(AquaticPolicy.TRANSPARENCY,10).putBoolean(AquaticPolicy.AUTO_LINE,false)
            .putBoolean(AquaticPolicy.REFRACTION,false).putBoolean(AquaticPolicy.RIPPLE,false)
            .putBoolean("aquatic_auto_fit",false).commit()}
        val target=FakePrefs()
        assertTrue(ClockPresets.restore(target,ClockPresets.snapshot(saved)))
        for(key in AquaticPolicy.intKeys+AquaticPolicy.booleanKeys)assertEquals(key,saved.map[key],target.map[key])
        for(key in AquaticPolicy.booleanKeys)assertEquals(key,2,WallpaperProfiles.type(key))
        for(key in AquaticPolicy.intKeys)assertEquals(key,3,WallpaperProfiles.type(key))
    }

    @Test fun presetStillRejectsUnknownKeysAndWrongTypes(){
        val target=FakePrefs().apply{edit().putInt("size",90).commit()}
        assertFalse(ClockPresets.restore(target,"""{"aquatic_unknown":true}"""))
        assertFalse(ClockPresets.restore(target,"""{"aquatic_ripple":3}"""))
        assertFalse(ClockPresets.restore(target,"""{"aquatic_waterline":true}"""))
        assertEquals(90,target.getInt("size",0))
    }

    @Test fun movingTheWaterlineTurnsAutomaticDetectionOff(){
        val prefs=FakePrefs().apply{edit().putString("depth_mode","AQUATIC").commit()}
        val edit=prefs.edit().putInt(AquaticPolicy.LINE,55)
        ClockFitPolicy.disableForManual(prefs,edit,AquaticPolicy.LINE);edit.commit()
        assertFalse(prefs.getBoolean(AquaticPolicy.AUTO_LINE,true))
        assertTrue(prefs.getBoolean("aquatic_auto_fit",true))
        val drag=prefs.edit();ClockFitPolicy.disableForManual(prefs,drag,"position");drag.commit()
        assertFalse(prefs.getBoolean("aquatic_auto_fit",true))
    }

    @Test fun autoFitCentresTheClockOnTheWaterInsideItsSpace(){
        assertEquals(400f,AquaticPolicy.fitTop(500f,200f,95f,900f),.001f)
        assertEquals(95f,AquaticPolicy.fitTop(150f,200f,95f,900f),.001f)
        assertEquals(500f,AquaticPolicy.fitTop(800f,200f,95f,700f),.001f)
        assertEquals(95f,AquaticPolicy.fitTop(500f,900f,95f,700f),.001f)
    }

    private fun assertLine(expected:Int,pixels:IntArray){
        val line=AquaticPolicy.detect(pixels,w,h)
        assertNotNull(line)
        assertEquals(expected/96f,line!!,2f/96f)
    }

    @Test fun findsBlueWaterBelowMountainsAndBlueSky()=assertLine(54,image{x,y->
        val ridge=28+kotlin.math.abs((x*3)%36-18)/2;val n=noise(x,y)
        when{y<ridge->rgb(120+n,170+n,225+n);y<54->rgb(95+n,85+n,70+n);else->rgb(40+n,95+n,150+n)}
    })

    @Test fun findsGreenLakeBelowTrees()=assertLine(45,image{x,y->
        val n=noise(x,y)
        when{y<20->rgb(200+n,205+n,205+n);y<45->rgb(60+n,75+n,30+n);else->rgb(45+n,125+n,105+n)}
    })

    @Test fun findsSunsetHorizonFromItsReflection()=assertLine(48,image{x,y->
        val away=if(y<48)47-y else y-48
        val glow=(210-away*5+(if(kotlin.math.abs(x-32)<6)30 else 0)).coerceAtLeast(20)
        val dim=if(y<48)0 else 25
        rgb(glow-dim,glow*6/10-dim/2,glow*3/10)
    })

    @Test fun leavesPicturesWithoutWaterToTheManualSlider(){
        assertNull(AquaticPolicy.detect(image{_,_->rgb(90,90,90)},w,h))
        assertNull(AquaticPolicy.detect(image{x,y->rgb(230-y,150-y/2,120+noise(x,y))},w,h))
        // Blue sky above sand, and plain vertical stripes.
        assertNull(AquaticPolicy.detect(image{x,y->val n=noise(x,y);if(y<50)rgb(110+n,170+n,230+n) else rgb(215+n,185+n,130+n)},w,h))
        assertNull(AquaticPolicy.detect(image{x,_->if(x/4%2==0)rgb(150,100,60) else rgb(60,40,30)},w,h))
        assertNull(AquaticPolicy.detect(IntArray(0),w,h))
    }

    // Over-under picture: sky, rock, lake, dark front edge, then the bright underwater scene.
    private fun overUnder(edge:(Int)->Int)=IntArray(96*416){i->val x=i%96;val y=i/96;val n=noise(x,y);val e=edge(x)
        when{y<e-70->rgb(150+n,170+n,195+n);y<e-50->rgb(90+n,80+n,60+n);y<e-3->rgb(30+n,70+n,105+n)
            y<e+1->rgb(12,30,45);else->rgb(5,95+n,165+n)}}

    @Test fun findsTheFrontEdgeOfAnOverUnderPicture(){
        val edge={x:Int->190+(6*kotlin.math.sin(x/14.0)).toInt()}
        val found=AquaticPolicy.frontEdge(overUnder(edge),96,416)
        assertNotNull(found)
        for(x in 6 until 90)assertEquals("$x",edge(x)/416f,found!![(x*found.size)/96],5f/416f)
    }

    @Test fun ordinaryPicturesHaveNoFrontEdge(){
        assertNull(AquaticPolicy.frontEdge(IntArray(96*416){val y=it/96;val n=noise(it%96,y);if(y<200)rgb(120+n,170+n,225+n) else rgb(40+n,95+n,150+n)},96,416))
        assertNull(AquaticPolicy.frontEdge(IntArray(96*416){rgb(200-it/96/4,150,120)},96,416))
        assertNull(AquaticPolicy.frontEdge(IntArray(0),96,416))
    }

    @Test fun glassNumeralsStandInTheWater(){
        for(line in listOf(.25f,.39f,.46f,.7f))for(count in 4..5){
            val box=AquaticPolicy.fitBox(2000f*line,900f,2000f,count)
            assertTrue(box[0]>0f&&box[2]<900f&&box[1]>0f&&box[3]<=1240.01f&&box[3]-box[1]>=439.9f)
            if(line<.5f)assertTrue(2000f*line in box[1]..box[3])
        }
    }

    @Test fun glassClockIsAvailableInEveryDepthMode(){
        for(mode in MultiStyleDepthClockView.DepthMode.entries){
            val prefs=FakePrefs().apply{edit().putString("depth_mode",mode.name).commit()}
            val aquatic=mode==MultiStyleDepthClockView.DepthMode.AQUATIC
            assertEquals(if(aquatic)GlassNumerals.CLEAR else null,GlassNumerals.active(prefs))
            for((choice,look) in listOf("clear" to GlassNumerals.CLEAR,"frost" to GlassNumerals.FROST,"style" to null)){
                prefs.edit().putString(GlassNumerals.KEY,choice).commit()
                assertEquals(look,GlassNumerals.active(prefs))
                val restored=FakePrefs()
                assertTrue(ClockPresets.restore(restored,ClockPresets.snapshot(prefs)))
                assertEquals(choice,restored.getString(GlassNumerals.KEY,null))
            }
        }
        assertFalse(ClockPresets.restore(FakePrefs(),"""{"glass_numerals":"ice"}"""))
        assertEquals(1,WallpaperProfiles.type(GlassNumerals.KEY))
    }

    @Test fun measuresTheBrightnessOfEachPictureRow(){
        val rows=AquaticPolicy.rowBrightness(IntArray(16*4){if(it/16<2)rgb(255,255,255) else if(it%2==0)rgb(255,255,255) else rgb(0,0,0)},16,4)
        assertEquals(1f,rows[0],.01f);assertEquals(.5f,rows[3],.01f)
    }

    @Test fun nothingStandsInFrontOfTheWaterUnlessAsked(){
        val saved=FakePrefs().apply{edit().putString("depth_mode","AQUATIC").putString("scene_depth_labels","Person, Mountain").commit()}
        assertFalse(saved.getBoolean(AquaticPolicy.SUBJECT,false))
        assertFalse(ClockPresets.snapshot(saved).contains(AquaticPolicy.SUBJECT))
    }
}
