package com.xebia.controller;

import java.util.Calendar;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import javax.validation.Valid;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.xebia.entity.Audit;
import com.xebia.entity.RefreshToken;
import com.xebia.entity.Role;
import com.xebia.entity.User;
import com.xebia.model.JwtResponse;
import com.xebia.model.LoginRequest;
import com.xebia.model.MessageResponse;
import com.xebia.model.RegisterRequest;
import com.xebia.model.TokenRefreshRequest;
import com.xebia.model.TokenRefreshResponse;
import com.xebia.exception.TokenRefreshException;
import com.xebia.repository.UserRepository;
import com.xebia.security.CustomUserDetails;
import com.xebia.security.JwtTokenProvider;
import com.xebia.service.RefreshTokenService;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

	@Autowired
	private AuthenticationManager authenticationManager;

	@Autowired
	private UserRepository userRepository;

	@Autowired
	private PasswordEncoder passwordEncoder;

	@Autowired
	private JwtTokenProvider jwtTokenProvider;

	@Autowired
	private RefreshTokenService refreshTokenService;

	@PostMapping("/login")
	public ResponseEntity<JwtResponse> authenticateUser(@Valid @RequestBody LoginRequest loginRequest) {
		Authentication authentication = authenticationManager.authenticate(
				new UsernamePasswordAuthenticationToken(
						loginRequest.getUsername(),
						loginRequest.getPassword()));

		SecurityContextHolder.getContext().setAuthentication(authentication);
		String jwt = jwtTokenProvider.generateToken(authentication);

		CustomUserDetails userDetails = (CustomUserDetails) authentication.getPrincipal();
		List<String> roles = userDetails.getAuthorities().stream()
				.map(GrantedAuthority::getAuthority)
				.collect(Collectors.toList());

		RefreshToken refreshToken = refreshTokenService.createRefreshToken(userDetails.getId());

		return ResponseEntity.ok(new JwtResponse(
				jwt,
				refreshToken.getToken(),
				userDetails.getId(),
				userDetails.getUsername(),
				userDetails.getEmail(),
				roles));
	}

	@PostMapping("/register")
	public ResponseEntity<MessageResponse> registerUser(@Valid @RequestBody RegisterRequest registerRequest) {
		if (userRepository.existsByUsername(registerRequest.getUsername())) {
			return ResponseEntity.badRequest()
					.body(new MessageResponse("Error: Username is already taken!"));
		}

		if (userRepository.existsByEmail(registerRequest.getEmail())) {
			return ResponseEntity.badRequest()
					.body(new MessageResponse("Error: Email is already in use!"));
		}

		Calendar calendar = Calendar.getInstance();
		User user = new User();
		user.setUsername(registerRequest.getUsername());
		user.setEmail(registerRequest.getEmail());
		user.setPassword(passwordEncoder.encode(registerRequest.getPassword()));
		user.setAudit(new Audit(calendar, calendar));

		Set<Role> roles = new HashSet<>();
		if (registerRequest.getRoles() != null && !registerRequest.getRoles().isEmpty()) {
			registerRequest.getRoles().forEach(role -> {
				if ("admin".equalsIgnoreCase(role)) {
					roles.add(Role.ROLE_ADMIN);
				} else {
					roles.add(Role.ROLE_USER);
				}
			});
		} else {
			roles.add(Role.ROLE_USER);
		}
		user.setRoles(roles);

		userRepository.save(user);

		return ResponseEntity.ok(new MessageResponse("User registered successfully!"));
	}

	@PostMapping("/refresh-token")
	public ResponseEntity<TokenRefreshResponse> refreshToken(
			@Valid @RequestBody TokenRefreshRequest request) {
		String requestRefreshToken = request.getRefreshToken();

		return refreshTokenService.findByToken(requestRefreshToken)
				.map(refreshTokenService::verifyExpiration)
				.map(RefreshToken::getUser)
				.map(user -> {
					CustomUserDetails userDetails = CustomUserDetails.build(user);
					UsernamePasswordAuthenticationToken authentication =
							new UsernamePasswordAuthenticationToken(
									userDetails, null, userDetails.getAuthorities());
					SecurityContextHolder.getContext().setAuthentication(authentication);

					String token = jwtTokenProvider.generateToken(authentication);
					RefreshToken newRefreshToken = refreshTokenService.createRefreshToken(user.getId());

					return ResponseEntity.ok(new TokenRefreshResponse(token, newRefreshToken.getToken()));
				})
				.orElseThrow(() -> new TokenRefreshException(requestRefreshToken,
						"Refresh token is not in database!"));
	}

	@PostMapping("/logout")
	public ResponseEntity<MessageResponse> logoutUser() {
		Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
		if (authentication != null && authentication.getPrincipal() instanceof CustomUserDetails) {
			CustomUserDetails userDetails = (CustomUserDetails) authentication.getPrincipal();
			refreshTokenService.deleteByUserId(userDetails.getId());
		}
		SecurityContextHolder.clearContext();
		return ResponseEntity.ok(new MessageResponse("User logged out successfully!"));
	}
}
