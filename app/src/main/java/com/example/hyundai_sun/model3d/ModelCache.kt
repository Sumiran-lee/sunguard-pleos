package com.example.hyundai_sun.model3d

import com.example.hyundai_sun.cabin.Vec3
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 완성된 3D 모델(메시 + AO)을 파일로 저장하고 읽는다. 처음 한 번만 만들고, 다음 실행부터는 파일에서 바로 읽는다.
 * 파일 이름에 [key](앱 설치·업데이트 시각 등)를 넣어 앱이 바뀌면 예전 파일을 쓰지 않는다.
 */
object ModelCache {

    private const val PREFIX = "grandeur-model-"
    private const val MAGIC = 0x47524E44 // "GRND"
    private const val FORMAT = 2

    fun file(dir: File, key: String) = File(dir, "$PREFIX${FORMAT}-${key.filter { it.isLetterOrDigit() }}.bin")

    fun read(file: File): Model3D? = runCatching { read(file.inputStream()) }.getOrNull()

    fun read(stream: InputStream): Model3D? = runCatching {
        DataInputStream(BufferedInputStream(stream, 1 shl 16)).use { input ->
            require(input.readInt() == MAGIC && input.readInt() == FORMAT && input.readInt() == Part.STRIDE)
            val parts = ArrayList<Part>()
            val partCount = input.readInt().also { require(it in 1..512) }
            var total = 0
            repeat(partCount) {
                val name = input.readUTF()
                val material = Material(Kind.entries[input.readInt()], input.readInt(), input.readFloat(), input.readInt())
                val count = input.readInt()
                require(count > 0 && count % (Part.STRIDE * 3) == 0 && count <= 15_000_000)
                total += count
                require(total <= 20_000_000)
                val bytes = ByteArray(count * 4)
                input.readFully(bytes)
                val floats = FloatArray(count)
                ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(floats)
                parts.add(Part(name, material, floats))
            }
            val wheels = LinkedHashMap<String, Vec3>()
            val wheelCount = input.readInt().also { require(it in 0..4) }
            repeat(wheelCount) {
                wheels[input.readUTF()] = Vec3(input.readDouble(), input.readDouble(), input.readDouble())
            }
            Model3D(parts, wheels)
        }
    }.getOrNull()

    /** 임시 파일에 쓴 뒤 이름을 바꿔, 중간에 끊겨도 깨진 파일이 남지 않게 한다. 같은 폴더의 예전 캐시는 지운다. */
    fun write(file: File, model: Model3D) {
        runCatching {
            file.parentFile?.mkdirs()
            val temp = File(file.parentFile, file.name + ".tmp")
            write(temp.outputStream(), model)
            if (!temp.renameTo(file)) temp.delete()
            file.parentFile?.listFiles { f -> f.name.startsWith(PREFIX) && f.name != file.name }?.forEach { it.delete() }
        }
    }

    /** Same binary format for the app cache and the compressed APK asset. */
    fun write(stream: OutputStream, model: Model3D) {
        DataOutputStream(BufferedOutputStream(stream, 1 shl 16)).use { out ->
            out.writeInt(MAGIC)
            out.writeInt(FORMAT)
            out.writeInt(Part.STRIDE)
            out.writeInt(model.parts.size)
            for (p in model.parts) {
                out.writeUTF(p.name)
                out.writeInt(p.material.kind.ordinal)
                out.writeInt(p.material.color)
                out.writeFloat(p.material.alpha)
                out.writeInt(p.material.inside)
                out.writeInt(p.vertices.size)
                val buffer = ByteBuffer.allocate(p.vertices.size * 4).order(ByteOrder.LITTLE_ENDIAN)
                buffer.asFloatBuffer().put(p.vertices)
                out.write(buffer.array())
            }
            out.writeInt(model.wheels.size)
            for ((name, c) in model.wheels) {
                out.writeUTF(name)
                out.writeDouble(c.x); out.writeDouble(c.y); out.writeDouble(c.z)
            }
        }
    }

}
