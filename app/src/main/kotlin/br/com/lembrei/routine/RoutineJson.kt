package br.com.lembrei.routine

import br.com.lembrei.data.Reminder
import br.com.lembrei.domain.RoutineDraft
import org.json.JSONObject

object RoutineJson {
    fun encode(d:RoutineDraft):JSONObject=JSONObject().put("title",d.title).put("at",d.at).put("kind",d.kind).put("notes",d.notes)
        .put("zone",d.zone).put("daily",d.daily).put("time",d.time).put("steps",d.steps)
        .put("startDate",d.startDate ?: JSONObject.NULL).put("endDate",d.endDate ?: JSONObject.NULL)
        .put("repeatLimit",d.repeatLimit).put("repeatMinutes",d.repeatMinutes).put("sound",d.sound).put("vibrate",d.vibrate)
        .put("location",d.location).put("address",d.address).put("contact",d.contact).put("dayBefore",d.dayBefore)
        .put("prepareMinutes",d.prepareMinutes ?: JSONObject.NULL).put("leaveMinutes",d.leaveMinutes ?: JSONObject.NULL)
        .put("snooze10",d.snooze10).put("snooze30",d.snooze30)
    fun decode(json:JSONObject):RoutineDraft {
        val allowed=setOf("title","at","kind","notes","zone","daily","time","steps","startDate","endDate","repeatLimit","repeatMinutes",
            "sound","vibrate","location","address","contact","dayBefore","prepareMinutes","leaveMinutes","snooze10","snooze30")
        require(json.keys().asSequence().all {it in allowed}) {"Campo de configuração não permitido"}
        fun string(key:String,default:String=""):String=if(!json.has(key))default else (json.get(key) as? String ?: error("Texto inválido"))
        fun number(key:String,default:Long):Long {
            if(!json.has(key))return default
            val value=json.get(key);require(value is Number && value.toDouble()==value.toLong().toDouble())
            return value.toLong()
        }
        fun int(key:String,default:Int):Int=number(key,default.toLong()).also {require(it in Int.MIN_VALUE..Int.MAX_VALUE)}.toInt()
        fun bool(key:String,default:Boolean):Boolean=if(!json.has(key))default else (json.get(key) as? Boolean ?: error("Opção inválida"))
        fun optionalString(key:String)=if(!json.has(key)||json.isNull(key))null else string(key)
        fun optionalInt(key:String)=if(!json.has(key)||json.isNull(key))null else int(key,0)
        require(json.has("title") && json.has("at"))
        return RoutineDraft(string("title"),number("at",0),string("kind","MEDICATION"),string("notes"),string("zone","America/Sao_Paulo"),
            bool("daily",false),string("time","08:00"),string("steps"),optionalString("startDate"),optionalString("endDate"),
            int("repeatLimit",3),int("repeatMinutes",10),bool("sound",true),bool("vibrate",true),string("location"),string("address"),string("contact"),
            bool("dayBefore",false),optionalInt("prepareMinutes"),optionalInt("leaveMinutes"),bool("snooze10",true),bool("snooze30",true)).validated()
    }
}

fun Reminder.toDraft():RoutineDraft {
    val d=if(configuration.isBlank())RoutineDraft(title,at,kind,notes,zone,daily,time,steps,repeatLimit=repeatLimit,repeatMinutes=repeatMinutes)
        else RoutineJson.decode(JSONObject(configuration))
    return d.copy(title=title,at=at,kind=kind,notes=notes,zone=zone,daily=daily,time=time,steps=steps,repeatLimit=repeatLimit,repeatMinutes=repeatMinutes)
}

internal fun RoutineDraft.occurrence(id:String,planId:String,at:Long,revision:Long,enabled:Boolean)=Reminder(id=id,title=title,at=at,
    kind=kind,notes=notes,zone=zone,daily=daily,time=time,steps=steps,repeatLimit=repeatLimit,repeatMinutes=repeatMinutes,
    revision=revision,planId=planId,schedulingEnabled=enabled,configuration=RoutineJson.encode(this).toString())
