package com.xiji.controller;

import cn.hutool.core.util.PhoneUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.xiji.common.annotation.OperationLog;
import com.xiji.common.i18n.MsgUtils;
import com.xiji.common.response.ResultVo;
import com.xiji.entity.domain.Family;
import com.xiji.entity.domain.User;
import com.xiji.entity.dto.request.ForgotPasswordRequest;
import com.xiji.entity.dto.request.MobileLoginRequest;
import com.xiji.entity.dto.request.MobileRegisterRequest;
import com.xiji.entity.dto.request.RefreshTokenRequest;
import com.xiji.entity.dto.request.SendSmsCodeRequest;
import com.xiji.entity.dto.response.MobileLoginResponse;
import com.xiji.entity.dto.response.MobileUserResponse;
import com.xiji.service.FamilyMemberService;
import com.xiji.service.FamilyService;
import com.xiji.service.RefreshTokenService;
import com.xiji.service.SmsService;
import com.xiji.service.SmsService.SmsSendResult;
import com.xiji.service.UserService;
import com.xiji.utils.AvatarUtils;
import com.xiji.utils.JwtUtils;
import com.xiji.utils.LoginAttemptUtils;
import com.xiji.utils.PasswordUtils;
import com.xiji.utils.ValidationUtils;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.BeanUtils;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;
import org.springframework.web.bind.annotation.*;
import jakarta.validation.Valid;

import java.util.HashMap;
import java.util.Map;

/**
 * 手机端认证相关接口
 */
@RestController
@RequestMapping("/api/v1/auth")
@Slf4j
@RequiredArgsConstructor
public class MobileAuthController {

    private final UserService userService;
    private final SmsService smsService;
    private final FamilyService familyService;
    private final FamilyMemberService familyMemberService;
    private final LoginAttemptUtils loginAttemptUtils;
    private final RefreshTokenService refreshTokenService;

    /**
     * 发送登录验证码
     * POST /send-code
     */
    @PostMapping("/send-code")
    public ResultVo sendLoginCode(@Valid @RequestBody SendSmsCodeRequest request) {
        String phone = request.getPhone();
        if (!PhoneUtil.isPhone(phone)) {
            return ResultVo.error(MsgUtils.get("auth.phone.invalid"));
        }

        // 检查手机号是否已注册
        User user = userService.getOne(new LambdaQueryWrapper<User>().eq(User::getPhone, phone));
        if (user == null) {
            return ResultVo.error(MsgUtils.get("auth.phone.not.registered"));
        }

        SmsSendResult result = smsService.sendSmsCode(phone, "login");
        return buildSendCodeResult(result);
    }

    /**
     * 登录
     * POST /login
     */
    @OperationLog(description = "用户登录")
    @PostMapping("/login")
    public ResultVo login(@RequestBody MobileLoginRequest request) {
        String mode = StringUtils.isNotEmpty(request.getMode()) ? request.getMode() : "password";
        User user = null;
        String loginIdentifier = null;

        if ("code".equals(mode)) {
            // 验证码登录
            if (StringUtils.isEmpty(request.getPhone())) {
                return ResultVo.error(MsgUtils.get("auth.phone.required"));
            }
            if (!ValidationUtils.isValidPhone(request.getPhone())) {
                return ResultVo.error(MsgUtils.get("auth.phone.invalid"));
            }
            loginIdentifier = request.getPhone();

            // 检查登录失败次数（防止暴力破解）
            if (loginAttemptUtils.isLoginBlocked(loginIdentifier)) {
                return ResultVo.error(lockedMessage(loginIdentifier));
            }

            if (StringUtils.isEmpty(request.getCode())) {
                return ResultVo.error(MsgUtils.get("auth.code.required"));
            }

            // 验证短信验证码
            if (!smsService.verifySmsCode(request.getPhone(), request.getCode(), "login")) {
                // 验证码错误，记录失败次数
                loginAttemptUtils.recordLoginFailure(loginIdentifier);
                return ResultVo.error(MsgUtils.get("auth.code.invalid"));
            }

            // 根据手机号查询用户
            user = userService.getOne(new LambdaQueryWrapper<User>().eq(User::getPhone, request.getPhone()));
            if (user == null) {
                // 用户不存在也记录失败（防止手机号枚举攻击）
                loginAttemptUtils.recordLoginFailure(loginIdentifier);
                return ResultVo.error(MsgUtils.get("auth.phone.not.registered"));
            }

            // 登录成功，清除失败记录
            loginAttemptUtils.clearLoginFailure(loginIdentifier);
        } else {
            // 密码登录
            if (StringUtils.isEmpty(request.getAccount())) {
                return ResultVo.error(MsgUtils.get("auth.account.required"));
            }
            loginIdentifier = request.getAccount();

            // 检查登录失败次数（防止暴力破解）
            if (loginAttemptUtils.isLoginBlocked(loginIdentifier)) {
                return ResultVo.error(lockedMessage(loginIdentifier));
            }

            if (StringUtils.isEmpty(request.getPassword())) {
                return ResultVo.error(MsgUtils.get("auth.password.required"));
            }

            // 根据账号查询用户（支持手机号或用户名）
            user = userService.getOne(new LambdaQueryWrapper<User>()
                .eq(User::getUsername, request.getAccount())
                .or()
                .eq(User::getPhone, request.getAccount())
                .or()
                .eq(User::getName, request.getAccount()));
            if (user == null) {
                // 用户不存在也记录失败（防止账号枚举攻击）
                loginAttemptUtils.recordLoginFailure(loginIdentifier);
                return ResultVo.error(MsgUtils.get("common.user.not.exist"));
            }

            // 验证密码
            if (!PasswordUtils.matches(request.getPassword(), user.getPassword())) {
                // 密码错误，记录失败次数
                loginAttemptUtils.recordLoginFailure(loginIdentifier);
                return ResultVo.error(MsgUtils.get("auth.password.incorrect"));
            }

            // 登录成功，清除失败记录
            loginAttemptUtils.clearLoginFailure(loginIdentifier);
        }

        // 检查用户状态
        if (user.getStatus() != null && user.getStatus() == 1) {
            log.warn("用户登录被拒绝，账号已禁用，userId={}", user.getId());
            return ResultVo.error(MsgUtils.get("auth.user.disabled"));
        }

        // 构建登录响应（access + refresh）
        MobileLoginResponse response = issueTokens(user);
        MobileUserResponse userResponse = new MobileUserResponse();
        BeanUtils.copyProperties(user, userResponse);
        userResponse.setId(user.getId());

        // 从当前家庭获取角色
        int role = 0; // 默认普通成员
        if (user.getCurrentFamilyId() != null) {
            Integer memberRole = familyMemberService.getMemberRole(user.getCurrentFamilyId(), user.getId());
            role = memberRole != null ? memberRole : 0;
        }
        userResponse.setRole(role);

        // 修改图片路径
        if (user.getAvatar() != null) {
            userResponse.setAvatar(AvatarUtils.processAvatarForResponse(user.getAvatar()));
        }

        // 设置昵称（使用name字段）
        userResponse.setNickname(user.getName());
        response.setUser(userResponse);

        log.info("用户登录成功，userId={}，mode={}", user.getId(), mode);
        return ResultVo.success(MsgUtils.get("auth.login.success"), response);
    }

    /**
     * 刷新token（免access token鉴权，凭refresh token校验）
     * POST /refresh
     */
    @PostMapping("/refresh")
    public ResponseEntity<ResultVo> refresh(@RequestBody(required = false) RefreshTokenRequest request) {
        String refreshToken = request != null ? request.getRefreshToken() : null;
        if (StringUtils.isEmpty(refreshToken)) {
            // 无refresh token，引导重新登录
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(ResultVo.error(401, MsgUtils.get("auth.refresh.missing")));
        }

        String userId = refreshTokenService.validate(refreshToken);
        if (userId == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(ResultVo.error(401, MsgUtils.get("auth.refresh.expired")));
        }

        User user = userService.getById(userId);
        if (user == null || (user.getStatus() != null && user.getStatus() == 1)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(ResultVo.error(401, MsgUtils.get("auth.refresh.user.invalid")));
        }

        // 轮换refresh token并签发新access token
        String newRefreshToken = refreshTokenService.rotate(refreshToken, userId);
        Map<String, Object> claims = buildTokenClaims(user);

        Map<String, Object> data = new HashMap<>();
        data.put("accessToken", JwtUtils.generateJwt(claims, JwtUtils.getAccessExpire()));
        data.put("refreshToken", newRefreshToken);
        return ResponseEntity.ok(ResultVo.success(MsgUtils.get("auth.refresh.success"), data));
    }

    /**
     * 登出（要求有效access token）
     * POST /logout
     */
    @OperationLog(description = "用户登出")
    @PostMapping("/logout")
    public ResultVo logout(HttpServletRequest request) {
        Long userId = (Long) request.getAttribute("userId");
        if (userId != null) {
            refreshTokenService.revokeAll(String.valueOf(userId));
            log.info("用户登出，已全端撤销refresh token，userId={}", userId);
        }
        return ResultVo.success(MsgUtils.get("auth.logout.success"));
    }

    /**
     * 发送注册验证码
     * POST /register/send-code
     */
    @PostMapping("/register/send-code")
    public ResultVo sendRegisterCode(@Valid @RequestBody SendSmsCodeRequest request) {
        String phone = request.getPhone();
        if (!PhoneUtil.isPhone(phone)) {
            return ResultVo.error(MsgUtils.get("auth.phone.invalid"));
        }

        // 检查手机号是否已注册
        if (userService.getOne(new LambdaQueryWrapper<User>().eq(User::getPhone, phone)) != null) {
            return ResultVo.error(MsgUtils.get("auth.phone.already.registered"));
        }

        SmsSendResult result = smsService.sendSmsCode(phone, "register");
        return buildSendCodeResult(result);
    }

    /**
     * 注册
     * POST /register
     */
    @OperationLog(description = "用户注册")
    @PostMapping("/register")
    @Transactional(rollbackFor = Exception.class)
    public ResultVo register(@Valid @RequestBody MobileRegisterRequest request) {
        if (!PhoneUtil.isPhone(request.getPhone())) {
            return ResultVo.error(MsgUtils.get("auth.phone.invalid"));
        }
        // 验证短信验证码
        if (!smsService.verifySmsCode(request.getPhone(), request.getCode(), "register")) {
            return ResultVo.error(MsgUtils.get("auth.code.invalid"));
        }
        // 检查手机号是否已注册
        if (userService.getOne(new LambdaQueryWrapper<User>().eq(User::getPhone, request.getPhone())) != null) {
            return ResultVo.error(MsgUtils.get("auth.phone.already.registered"));
        }

        try {
            // 创建用户（ID 由 MyBatis-Plus 雪花算法生成）
            User user = new User();
            user.setUsername(request.getPhone()); // 使用手机号作为用户名
            user.setName(request.getNickname());
            user.setPhone(request.getPhone());
            user.setPassword(PasswordUtils.encode(request.getPassword()));
            user.setStatus(0); // 默认正常状态
            // 创建时间和更新时间由MyBatis-Plus自动填充
            if (!userService.save(user)) {
                return ResultVo.error(MsgUtils.get("auth.register.failed"));
            }

            // 注册成功后，自动创建家庭
            Long familyId;
            int role = 0; // 默认普通成员

            String familyName = request.getNickname() + "的家庭";
            Family family = familyService.createFamily(familyName, user.getId());
            familyId = family.getId();
            // 将用户加入家庭（通过family_member表），创建者自动成为管理员
            familyMemberService.addMemberToFamily(familyId, user.getId(), 1);
            role = 1; // 创建者自动成为管理员
            // 设置当前选择的家庭
            user.setCurrentFamilyId(family.getId());
            userService.updateById(user);
            log.info("用户注册成功并创建家庭，userId={}，familyId={}", user.getId(), familyId);

            // 构建响应（access + refresh）
            MobileLoginResponse response = issueTokens(user);

            MobileUserResponse userResponse = new MobileUserResponse();
            userResponse.setId(user.getId());
            userResponse.setNickname(user.getName());
            userResponse.setPhone(user.getPhone());
            userResponse.setRole(role);
            userResponse.setEmail(user.getEmail());
            response.setUser(userResponse);

            return ResultVo.success(MsgUtils.get("auth.register.success"), response);
        } catch (Exception e) {
            log.error("用户注册失败，phone={}", ValidationUtils.maskPhone(request.getPhone()), e);
            // 手动标记事务回滚
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
            // 返回统一格式的错误信息
            return ResultVo.error(MsgUtils.get("auth.register.failed.detail", e.getMessage()));
        }
    }

    /**
     * 发送忘记密码验证码
     * POST /forgot-password/send-code
     */
    @OperationLog(description = "忘记密码发送验证码")
    @PostMapping("/forgot-password/send-code")
    public ResultVo sendForgotPasswordCode(@Valid @RequestBody SendSmsCodeRequest request) {
        String phone = request.getPhone();
        if (!PhoneUtil.isPhone(phone)) {
            return ResultVo.error(MsgUtils.get("auth.phone.invalid"));
        }

        // 检查手机号是否已注册
        User user = userService.getOne(new LambdaQueryWrapper<User>().eq(User::getPhone, phone));
        if (user == null) {
            return ResultVo.error(MsgUtils.get("auth.phone.not.registered"));
        }

        SmsSendResult result = smsService.sendSmsCode(phone, "forgot-password");
        return buildSendCodeResult(result);
    }

    /**
     * 重置密码
     * POST /forgot-password/reset
     */
    @OperationLog(description = "重置密码")
    @PostMapping("/forgot-password/reset")
    public ResultVo resetPassword(@Valid @RequestBody ForgotPasswordRequest request) {
        if (!PhoneUtil.isPhone(request.getPhone())) {
            return ResultVo.error(MsgUtils.get("auth.phone.invalid"));
        }
        // 验证短信验证码（使用forgot-password类型）
        if (!smsService.verifySmsCode(request.getPhone(), request.getCode(), "forgot-password")) {
            return ResultVo.error(MsgUtils.get("auth.code.invalid"));
        }

        // 查询用户
        User user = userService.getOne(new LambdaQueryWrapper<User>().eq(User::getPhone, request.getPhone()));
        if (user == null) {
            return ResultVo.error(MsgUtils.get("auth.phone.not.registered"));
        }

        // 更新密码
        user.setPassword(PasswordUtils.encode(request.getNewPassword()));
        // 更新时间由MyBatis-Plus自动填充

        if (userService.updateById(user)) {
            log.info("密码重置成功，userId={}", user.getId());
            return ResultVo.success(MsgUtils.get("auth.password.reset.success"));
        } else {
            log.error("密码重置失败，userId={}", user.getId());
            return ResultVo.error(MsgUtils.get("auth.password.reset.failed"));
        }
    }

    /**
     * 发送验证码三处共用的响应组装（开发模式返回验证码，生产模式仅提示已发送）
     */
    private ResultVo buildSendCodeResult(SmsSendResult result) {
        if (result.isSuccess()) {
            if (result.getCode() != null) {
                // 开发模式：返回验证码给前端
                Map<String, String> data = new HashMap<>();
                data.put("code", result.getCode());
                data.put("message", MsgUtils.get("auth.code.sent.dev.detail"));
                return ResultVo.success(MsgUtils.get("auth.code.sent.dev"), data);
            } else {
                // 生产模式：发送短信成功
                return ResultVo.success(MsgUtils.get("auth.code.sent"));
            }
        } else {
            return ResultVo.error(MsgUtils.get("auth.code.send.failed"));
        }
    }

    /**
     * 登录锁定提示（分钟数占位）
     */
    private String lockedMessage(String loginIdentifier) {
        Long remainingTime = loginAttemptUtils.getRemainingLockTime(loginIdentifier);
        long minutes = remainingTime > 0 ? (remainingTime / 60) + 1 : 1;
        return MsgUtils.get("auth.login.locked", minutes);
    }

    /**
     * JWT 载荷：username + 字符串化雪花 id
     * （19 位 id 超 JS 2^53 精度，JWT/JSON 数字域均会截断）
     */
    private Map<String, Object> buildTokenClaims(User user) {
        Map<String, Object> claims = new HashMap<>();
        claims.put("username", user.getUsername());
        claims.put("id", String.valueOf(user.getId()));
        return claims;
    }

    /**
     * 签发双 token：access（短有效期）+ refresh（长有效期）。
     * 登录与注册共用，避免两处载荷/签发逻辑漂移。
     */
    private MobileLoginResponse issueTokens(User user) {
        MobileLoginResponse response = new MobileLoginResponse();
        response.setAccessToken(
                JwtUtils.generateJwt(buildTokenClaims(user), JwtUtils.getAccessExpire()));
        response.setRefreshToken(refreshTokenService.generate(String.valueOf(user.getId())));
        return response;
    }
}
