#![cfg_attr(all(not(test), target_os = "android"), no_std)]

#[cfg(all(not(test), target_os = "android"))]
use core::ffi::c_void;
use core::mem::transmute;

type JniEnv = *const *const usize;
type JObject = usize;

type FnGetVersion = unsafe extern "system" fn(env: JniEnv) -> i32;
type FnGetArrayLength = unsafe extern "system" fn(env: JniEnv, array: JObject) -> i32;
type FnGetByteArrayRegion =
    unsafe extern "system" fn(env: JniEnv, array: JObject, start: i32, len: i32, buf: *mut i8);
type FnGetIntArrayRegion =
    unsafe extern "system" fn(env: JniEnv, array: JObject, start: i32, len: i32, buf: *mut i32);
type FnSetByteArrayRegion =
    unsafe extern "system" fn(env: JniEnv, array: JObject, start: i32, len: i32, buf: *const i8);

#[cfg(all(not(test), target_os = "android"))]
#[panic_handler]
fn panic(_info: &core::panic::PanicInfo) -> ! {
    loop {}
}

#[cfg(all(not(test), target_os = "android"))]
#[no_mangle]
pub unsafe extern "C" fn memcpy(dest: *mut c_void, src: *const c_void, n: usize) -> *mut c_void {
    let d = dest as *mut u8;
    let s = src as *const u8;
    let mut i = 0usize;
    while i < n {
        *d.add(i) = *s.add(i);
        i += 1;
    }
    dest
}

#[cfg(all(not(test), target_os = "android"))]
#[no_mangle]
pub unsafe extern "C" fn memset(s: *mut c_void, c: i32, n: usize) -> *mut c_void {
    let d = s as *mut u8;
    let byte = c as u8;
    let mut i = 0usize;
    while i < n {
        *d.add(i) = byte;
        i += 1;
    }
    s
}

#[cfg(all(not(test), target_os = "android"))]
#[no_mangle]
pub unsafe extern "C" fn memcmp(s1: *const c_void, s2: *const c_void, n: usize) -> i32 {
    let p1 = s1 as *const u8;
    let p2 = s2 as *const u8;
    let mut i = 0usize;
    while i < n {
        let a = *p1.add(i);
        let b = *p2.add(i);
        if a != b {
            return (a as i32) - (b as i32);
        }
        i += 1;
    }
    0
}

#[inline]
unsafe fn jni_fn(env: JniEnv, index: usize) -> usize {
    let table = *env;
    *table.add(index)
}

#[inline]
pub fn permute_bits_slice(
    input: &[u8],
    len: usize,
    perm: &[i32],
    encrypt_mode: bool,
    output: &mut [u8],
) -> bool {
    if len == 0 || len > input.len() || len > output.len() {
        return false;
    }
    let n_bits = len << 3;
    if perm.len() < n_bits {
        return false;
    }

    for b in output[..len].iter_mut() {
        *b = 0;
    }

    if encrypt_mode {
        for i in 0..n_bits {
            let p = perm[i] as usize;
            if p >= n_bits {
                return false;
            }
            let bit = (input[p >> 3] >> (7 - (p & 7))) & 1;
            if bit != 0 {
                output[i >> 3] |= 1u8 << (7 - (i & 7));
            }
        }
    } else {
        for i in 0..n_bits {
            let bit = (input[i >> 3] >> (7 - (i & 7))) & 1;
            if bit != 0 {
                let p = perm[i] as usize;
                if p >= n_bits {
                    return false;
                }
                output[p >> 3] |= 1u8 << (7 - (p & 7));
            }
        }
    }
    true
}

#[inline]
pub fn find_rsfm_slice(slice: &[u8]) -> Option<usize> {
    if slice.len() < 4 {
        return None;
    }
    let limit = slice.len() - 4;
    let mut i = 0usize;
    while i <= limit {
        if slice[i] == b'R' && slice[i + 1] == b'S' && slice[i + 2] == b'F' && slice[i + 3] == b'm'
        {
            return Some(i);
        }
        i += 1;
    }
    None
}

#[inline]
fn div_u32_no_libcall(num: u32, den: u32) -> u32 {
    if den == 0 {
        return 0;
    }
    if den == 195_840 {
        // 768 * 255 constant divisor for standard 32x24 motion grid
        return num / 195_840;
    }
    let mut rem = 0u32;
    let mut quot = 0u32;
    let mut i = 32u32;
    while i > 0 {
        i -= 1;
        rem = (rem << 1) | ((num >> i) & 1);
        if rem >= den {
            rem -= den;
            quot |= 1u32 << i;
        }
    }
    quot
}

#[inline]
pub fn motion_permille_slice(curr: &[u8], prev: &mut [u8], count: usize) -> i32 {
    if count == 0 || count > curr.len() || count > prev.len() {
        return 0;
    }
    let mut diff_sum = 0u32;
    let mut i = 0usize;
    while i < count {
        let c = curr[i] as u32;
        let p = prev[i] as u32;
        let d = if c >= p { c - p } else { p - c };
        diff_sum += d;
        prev[i] = (((p * 3) + c) >> 2) as u8;
        i += 1;
    }
    let den = (count as u32) * 255;
    let num = diff_sum * 1000;
    let permille = div_u32_no_libcall(num, den);
    if permille > 1000 {
        1000
    } else {
        permille as i32
    }
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_openvision_dvr_RustNativeCore_nativeVerifyJni(
    env: JniEnv,
    _cls: JObject,
) -> i32 {
    if env.is_null() {
        return 0;
    }
    let get_version: FnGetVersion = transmute(jni_fn(env, 4));
    let ver = get_version(env);
    if ver >= 0x0001_0001 && ver <= 0x0020_0000 {
        1
    } else {
        0
    }
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_openvision_dvr_RustNativeCore_nativePermuteBits(
    env: JniEnv,
    _cls: JObject,
    input: JObject,
    offset: i32,
    len: i32,
    perm: JObject,
    encrypt_mode: i32,
    output: JObject,
) -> i32 {
    if env.is_null() || input == 0 || perm == 0 || output == 0 {
        return 0;
    }
    if offset < 0 || len <= 0 || len > 2048 {
        return 0;
    }
    let u_len = len as usize;
    let n_bits = (u_len << 3) as i32;

    let get_len: FnGetArrayLength = transmute(jni_fn(env, 171));
    let in_len = get_len(env, input);
    let perm_len = get_len(env, perm);
    let out_len = get_len(env, output);

    if in_len < len || offset > in_len - len || perm_len < n_bits || out_len < len {
        return 0;
    }

    let mut in_buf = [0u8; 2048];
    let mut out_buf = [0u8; 2048];
    let mut perm_buf = [0i32; 16384];

    let get_byte_region: FnGetByteArrayRegion = transmute(jni_fn(env, 200));
    let get_int_region: FnGetIntArrayRegion = transmute(jni_fn(env, 203));
    let set_byte_region: FnSetByteArrayRegion = transmute(jni_fn(env, 208));

    get_byte_region(env, input, offset, len, in_buf.as_mut_ptr() as *mut i8);
    get_int_region(env, perm, 0, n_bits, perm_buf.as_mut_ptr());

    if !permute_bits_slice(
        &in_buf[..u_len],
        u_len,
        &perm_buf[..(n_bits as usize)],
        encrypt_mode != 0,
        &mut out_buf[..u_len],
    ) {
        return 0;
    }

    set_byte_region(env, output, 0, len, out_buf.as_ptr() as *const i8);
    1
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_openvision_dvr_RustNativeCore_nativeFindRsfm(
    env: JniEnv,
    _cls: JObject,
    buf: JObject,
    start: i32,
    end: i32,
) -> i32 {
    if env.is_null() || buf == 0 || start < 0 || end <= start {
        return -1;
    }
    let get_len: FnGetArrayLength = transmute(jni_fn(env, 171));
    let arr_len = get_len(env, buf);
    let clamped_end = if end > arr_len { arr_len } else { end };
    if clamped_end - start < 4 {
        return -1;
    }

    let get_byte_region: FnGetByteArrayRegion = transmute(jni_fn(env, 200));
    let mut window = [0u8; 4096];
    let mut pos = start;

    while clamped_end - pos >= 4 {
        let remain = clamped_end - pos;
        let chunk = if remain > 4096 { 4096 } else { remain };
        get_byte_region(env, buf, pos, chunk, window.as_mut_ptr() as *mut i8);
        if let Some(rel) = find_rsfm_slice(&window[..(chunk as usize)]) {
            return pos + (rel as i32);
        }
        if pos >= clamped_end - chunk {
            break;
        }
        pos += chunk - 3;
    }
    -1
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_openvision_dvr_RustNativeCore_nativeMotionPermille(
    env: JniEnv,
    _cls: JObject,
    curr_luma: JObject,
    prev_luma: JObject,
    count: i32,
) -> i32 {
    if env.is_null() || curr_luma == 0 || prev_luma == 0 || count <= 0 || count > 1024 {
        return 0;
    }
    let get_len: FnGetArrayLength = transmute(jni_fn(env, 171));
    if get_len(env, curr_luma) < count || get_len(env, prev_luma) < count {
        return 0;
    }

    let mut curr = [0u8; 1024];
    let mut prev = [0u8; 1024];
    let u_count = count as usize;

    let get_byte_region: FnGetByteArrayRegion = transmute(jni_fn(env, 200));
    let set_byte_region: FnSetByteArrayRegion = transmute(jni_fn(env, 208));

    get_byte_region(env, curr_luma, 0, count, curr.as_mut_ptr() as *mut i8);
    get_byte_region(env, prev_luma, 0, count, prev.as_mut_ptr() as *mut i8);

    let score = motion_permille_slice(&curr[..u_count], &mut prev[..u_count], u_count);
    set_byte_region(env, prev_luma, 0, count, prev.as_ptr() as *const i8);
    score
}

#[cfg(test)]
mod tests {
    use super::*;

    fn compute_perm_bits_14() -> [i32; 112] {
        let n = 112usize;
        let mut ring = [0usize; 112];
        for i in 0..n {
            ring[i] = i;
        }
        let mut ring_len = n;
        let mut esi_pos = ((n - 1) + (2 % n)) % n;
        let mut out = [0i32; 112];
        for step in 0..n {
            let m = ring_len;
            esi_pos = (esi_pos + (2 % m)) % m;
            let rem_pos = (esi_pos + 1) % m;
            out[step] = ring[rem_pos] as i32;
            for j in rem_pos..(m - 1) {
                ring[j] = ring[j + 1];
            }
            ring_len -= 1;
            if rem_pos < esi_pos {
                esi_pos -= 1;
            }
        }
        out
    }

    #[test]
    fn raysharp_permute_roundtrip_works() {
        let perm = compute_perm_bits_14();
        let plain = [0x00, 0x00, 0x1F, 0x00, 0x00, 0x00, 0x50, 0x00, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00];
        let mut enc = [0u8; 14];
        let mut dec = [0u8; 14];

        assert!(permute_bits_slice(&plain, 14, &perm, true, &mut enc));
        assert_ne!(enc, plain);
        assert!(permute_bits_slice(&enc, 14, &perm, false, &mut dec));
        assert_eq!(dec, plain);
    }

    #[test]
    fn find_rsfm_detects_magic_header() {
        let mut data = [0u8; 128];
        data[77..81].copy_from_slice(b"RSFm");
        assert_eq!(find_rsfm_slice(&data), Some(77));
        assert_eq!(find_rsfm_slice(&data[..76]), None);
    }

    #[test]
    fn motion_permille_scores_diff_and_damps_prev() {
        let curr = [200u8; 768];
        let mut prev = [0u8; 768];
        let score = motion_permille_slice(&curr, &mut prev, 768);
        assert!(score > 750 && score <= 800, "unexpected score: {}", score);
        // After 1 tick at 0.25 alpha, prev moves from 0 to 50
        assert_eq!(prev[0], 50);
    }
}
