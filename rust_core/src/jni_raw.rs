use std::ffi::{CStr, CString};
use std::os::raw::{c_char, c_void};

pub type JniEnv = *mut *const *const c_void;
pub type JClass = *mut c_void;
pub type JString = *mut c_void;
pub type JByteArray = *mut c_void;
pub type JFloatArray = *mut c_void;
pub type JSize = i32;

// Verified directly against Android NDK 27.2.12479018 jni.h (struct JNINativeInterface)
const IDX_NEW_STRING_UTF: usize = 167;
const IDX_GET_STRING_UTF_CHARS: usize = 169;
const IDX_RELEASE_STRING_UTF_CHARS: usize = 170;
const IDX_GET_ARRAY_LENGTH: usize = 171;
const IDX_NEW_BYTE_ARRAY: usize = 176;
const IDX_NEW_FLOAT_ARRAY: usize = 181;
const IDX_GET_BYTE_ARRAY_REGION: usize = 200;
const IDX_GET_FLOAT_ARRAY_REGION: usize = 205;
const IDX_SET_BYTE_ARRAY_REGION: usize = 208;
const IDX_SET_FLOAT_ARRAY_REGION: usize = 213;

pub unsafe fn to_jstring(env: JniEnv, s: &str) -> JString {
    let clean: String = s
        .chars()
        .filter(|&c| (c as u32) <= 0xFFFF && c != '\0')
        .collect();
    let cstr = CString::new(clean).unwrap_or_else(|_| CString::new("").unwrap());
    let vtable = *env;
    let func: extern "C" fn(JniEnv, *const c_char) -> JString =
        std::mem::transmute(*vtable.add(IDX_NEW_STRING_UTF));
    func(env, cstr.as_ptr())
}

#[allow(dead_code)]
pub unsafe fn from_jstring(env: JniEnv, jstr: JString) -> String {
    if jstr.is_null() {
        return String::new();
    }
    let vtable = *env;
    let get_fn: extern "C" fn(JniEnv, JString, *mut u8) -> *const c_char =
        std::mem::transmute(*vtable.add(IDX_GET_STRING_UTF_CHARS));
    let rel_fn: extern "C" fn(JniEnv, JString, *const c_char) =
        std::mem::transmute(*vtable.add(IDX_RELEASE_STRING_UTF_CHARS));

    let ptr = get_fn(env, jstr, std::ptr::null_mut());
    if ptr.is_null() {
        return String::new();
    }
    let out = CStr::from_ptr(ptr).to_string_lossy().into_owned();
    rel_fn(env, jstr, ptr);
    out
}

pub unsafe fn from_jbyte_array(env: JniEnv, arr: JByteArray) -> Vec<u8> {
    if arr.is_null() {
        return Vec::new();
    }
    let vtable = *env;
    let len_fn: extern "C" fn(JniEnv, *mut c_void) -> JSize =
        std::mem::transmute(*vtable.add(IDX_GET_ARRAY_LENGTH));
    let len = len_fn(env, arr);
    if len <= 0 {
        return Vec::new();
    }
    let mut buf = vec![0u8; len as usize];
    let get_fn: extern "C" fn(JniEnv, JByteArray, JSize, JSize, *mut i8) =
        std::mem::transmute(*vtable.add(IDX_GET_BYTE_ARRAY_REGION));
    get_fn(env, arr, 0, len, buf.as_mut_ptr() as *mut i8);
    buf
}

pub unsafe fn to_jbyte_array(env: JniEnv, data: &[u8]) -> JByteArray {
    let vtable = *env;
    let new_fn: extern "C" fn(JniEnv, JSize) -> JByteArray =
        std::mem::transmute(*vtable.add(IDX_NEW_BYTE_ARRAY));
    let arr = new_fn(env, data.len() as JSize);
    if !arr.is_null() && !data.is_empty() {
        let set_fn: extern "C" fn(JniEnv, JByteArray, JSize, JSize, *const i8) =
            std::mem::transmute(*vtable.add(IDX_SET_BYTE_ARRAY_REGION));
        set_fn(env, arr, 0, data.len() as JSize, data.as_ptr() as *const i8);
    }
    arr
}

pub unsafe fn from_jfloat_array(env: JniEnv, arr: JFloatArray) -> Vec<f32> {
    if arr.is_null() {
        return Vec::new();
    }
    let vtable = *env;
    let len_fn: extern "C" fn(JniEnv, *mut c_void) -> JSize =
        std::mem::transmute(*vtable.add(IDX_GET_ARRAY_LENGTH));
    let len = len_fn(env, arr);
    if len <= 0 {
        return Vec::new();
    }
    let mut buf = vec![0.0f32; len as usize];
    let get_fn: extern "C" fn(JniEnv, JFloatArray, JSize, JSize, *mut f32) =
        std::mem::transmute(*vtable.add(IDX_GET_FLOAT_ARRAY_REGION));
    get_fn(env, arr, 0, len, buf.as_mut_ptr());
    buf
}

pub unsafe fn to_jfloat_array(env: JniEnv, data: &[f32]) -> JFloatArray {
    let vtable = *env;
    let new_fn: extern "C" fn(JniEnv, JSize) -> JFloatArray =
        std::mem::transmute(*vtable.add(IDX_NEW_FLOAT_ARRAY));
    let arr = new_fn(env, data.len() as JSize);
    if !arr.is_null() && !data.is_empty() {
        let set_fn: extern "C" fn(JniEnv, JFloatArray, JSize, JSize, *const f32) =
            std::mem::transmute(*vtable.add(IDX_SET_FLOAT_ARRAY_REGION));
        set_fn(env, arr, 0, data.len() as JSize, data.as_ptr());
    }
    arr
}

pub fn json_escape(s: &str) -> String {
    let mut out = String::with_capacity(s.len() + 8);
    for ch in s.chars() {
        match ch {
            '"' => out.push_str("\\\""),
            '\\' => out.push_str("\\\\"),
            '\n' => out.push_str("\\n"),
            '\r' => out.push_str("\\r"),
            '\t' => out.push_str("\\t"),
            c if (c as u32) >= 0x20 && (c as u32) <= 0xFFFF => out.push(c),
            _ => {}
        }
    }
    out
}
