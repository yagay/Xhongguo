package com.yagay.xhongguo.hooks

internal object DexTypeDescriptor {
    fun of(type:Class<*>):String=if(type.isPrimitive)when(type) {
        Integer.TYPE->"I"
        Void.TYPE->"V"
        java.lang.Boolean.TYPE->"Z"
        java.lang.Byte.TYPE->"B"
        java.lang.Short.TYPE->"S"
        java.lang.Character.TYPE->"C"
        java.lang.Long.TYPE->"J"
        java.lang.Float.TYPE->"F"
        java.lang.Double.TYPE->"D"
        else->type.name
    }else if(type.isArray)type.name.replace('.','/') else "L"+type.name.replace('.','/')+";"

}
